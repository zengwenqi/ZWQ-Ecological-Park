"""评测运行器：并发执行、续跑、取消与重跑失败（docs/04 §10.3）。

运行在进程内后台任务中执行；Java 侧只轮询状态，不参与调度。
检索降级为 chunk_meta 词面检索，生成与 judge 走 DeepSeek 客户端。
"""

from __future__ import annotations

import asyncio
import logging
import time
from dataclasses import dataclass
from typing import Any

from agenthub_ai.api.schemas import EvalRunConfig, EvalRunCreateRequest, EvalRetryFailedRequest
from agenthub_ai.eval.judge import JudgeCache, JudgeError, get_judge_cache, judge_case
from agenthub_ai.eval.metrics import (
    aggregate_metrics,
    extract_citations,
    percentile,
    recall_at_k,
    reciprocal_rank,
)
from agenthub_ai.eval.retriever import RetrievedChunk, build_context, retrieve
from agenthub_ai.eval.store import EvalCase, EvalResultRow, EvalRunRow, EvalStore, run_timestamps
from agenthub_ai.infra.db import DatabaseUnavailable, MySqlDatabase, get_database
from agenthub_ai.infra.errors import ApiError
from agenthub_ai.infra.ids import ulid
from agenthub_ai.llm.deepseek import DeepSeekClient, LLMError
from agenthub_ai.settings import Settings

logger = logging.getLogger(__name__)

_TERMINAL_STATUSES = ("completed", "failed", "cancelled")


@dataclass(slots=True)
class _RunSession:
    task: asyncio.Task[None]
    cancel_event: asyncio.Event


_sessions: dict[str, _RunSession] = {}


def _now_ms() -> int:
    return int(time.time() * 1000)


def _snapshot_config(config: EvalRunConfig, settings: Settings) -> dict[str, Any]:
    """校验并展开配置快照；非法取值映射 60007 / 60010。"""

    if config.concurrency < 1:
        raise ApiError(60007, "并发数必须大于 0")
    if config.concurrency > settings.eval.max_concurrency:
        raise ApiError(60010, f"并发数不能超过 {settings.eval.max_concurrency}")
    if config.maxTokens < 64 or config.maxTokens > 8192:
        raise ApiError(60007, "maxTokens 取值范围为 64-8192")
    retrieval = config.retrieval
    if min(retrieval.denseTopK, retrieval.sparseTopK, retrieval.rerankTopK, retrieval.rrfK) < 1:
        raise ApiError(60007, "检索 topK 与 rrfK 必须为正整数")
    if not 0 <= retrieval.rerankMinScore <= 1:
        raise ApiError(60007, "rerankMinScore 取值范围为 0-1")
    engine = (retrieval.engine or "lexical").strip().lower()
    if engine not in ("lexical", "pipeline"):
        raise ApiError(60007, "engine 仅支持 lexical 或 pipeline")
    if engine == "pipeline" and not config.retrievalOnly:
        raise ApiError(60007, "pipeline 引擎仅支持 retrievalOnly 模式")
    kind = (config.kind or "standard").strip().lower()
    if kind not in ("standard", "regression"):
        raise ApiError(60007, "kind 仅支持 standard 或 regression")
    if kind == "regression" and not config.retrievalOnly:
        raise ApiError(60007, "回归运行必须为 retrievalOnly 模式")
    if config.maxCases < 0:
        raise ApiError(60007, "maxCases 不能为负数")

    model = (config.model or settings.default_model).strip()
    if not model:
        raise ApiError(60007, "model 不能为空")
    judge_model = (config.judgeModel or model).strip()
    retrieval_snapshot = retrieval.model_dump()
    retrieval_snapshot["engine"] = engine
    return {
        "kbIds": list(config.kbIds),
        "retrieval": retrieval_snapshot,
        "promptVersions": dict(config.promptVersions),
        "model": model,
        "judgeModel": judge_model,
        "concurrency": config.concurrency,
        "seed": config.seed,
        "maxTokens": config.maxTokens,
        "maxCases": config.maxCases,
        "retrievalOnly": bool(config.retrievalOnly),
        "kind": kind,
        "baselineRunId": config.baselineRunId or None,
    }


def _created_payload(run: EvalRunRow) -> dict[str, Any]:
    _, _, created_at = run_timestamps(run)
    return {
        "runId": run.id,
        "datasetId": run.dataset_id,
        "status": run.status,
        "total": run.total,
        "createdAt": created_at,
    }


def run_detail(run: EvalRunRow) -> dict[str, Any]:
    started_at, finished_at, created_at = run_timestamps(run)
    return {
        "runId": run.id,
        "datasetId": run.dataset_id,
        "name": run.name,
        "status": run.status,
        "progress": run.progress,
        "total": run.total,
        "succeeded": run.succeeded,
        "failed": run.failed,
        "metrics": run.metrics,
        "errorMessage": run.error_message,
        "startedAt": started_at,
        "finishedAt": finished_at,
        "createdAt": created_at,
    }


def _gateway_client(
    settings: Settings,
    base_url: str | None,
    api_key: str | None,
    fallback: DeepSeekClient,
) -> DeepSeekClient:
    """按 Java 下发的模型网关参数建客户端；缺省时沿用智能面默认上游。"""

    if not base_url and not api_key:
        return fallback
    return DeepSeekClient(settings, base_url=base_url or None, api_key=api_key or None)


def _clients_for(
    settings: Settings,
    runtime: Any,
    client: DeepSeekClient,
) -> tuple[DeepSeekClient, DeepSeekClient]:
    """返回 (生成模型客户端, 裁判模型客户端)。

    runtime 为 Java 下发的模型运行时参数；裁判未单独配置网关时复用生成模型网关，
    因为多数场景裁判与生成使用同一上游。
    """

    model_client = _gateway_client(settings, runtime.baseUrl, runtime.apiKey, client)
    judge_client = _gateway_client(
        settings,
        runtime.judgeBaseUrl or runtime.baseUrl,
        runtime.judgeApiKey or runtime.apiKey,
        model_client,
    )
    return model_client, judge_client


def _schedule(
    run_id: str,
    *,
    store: EvalStore,
    client: DeepSeekClient,
    settings: Settings,
    judge_client: DeepSeekClient | None = None,
) -> None:
    cancel_event = asyncio.Event()
    task = asyncio.create_task(
        execute_run(
            run_id,
            store=store,
            client=client,
            judge_client=judge_client or client,
            settings=settings,
            cancel_event=cancel_event,
        )
    )
    _sessions[run_id] = _RunSession(task=task, cancel_event=cancel_event)
    task.add_done_callback(lambda _: _sessions.pop(run_id, None))


async def create_run(
    payload: EvalRunCreateRequest,
    *,
    store: EvalStore,
    client: DeepSeekClient,
    settings: Settings,
) -> dict[str, Any]:
    """创建运行并立即返回；runId 由 Java 生成，重复提交返回既有运行。"""

    existing = await store.get_run(payload.runId)
    if existing is not None:
        logger.info(
            "eval_run_exists",
            extra={"event": "eval_run_exists", "runId": payload.runId, "existing": True},
        )
        return _created_payload(existing)

    dataset = await store.get_dataset(payload.datasetId)
    if dataset is None:
        raise ApiError(60002)
    config = _snapshot_config(payload.runConfig, settings)
    cases = await store.list_cases(payload.datasetId)
    if not cases:
        raise ApiError(60002)
    max_cases = int(config.get("maxCases") or 0)
    if max_cases > 0:
        cases = cases[:max_cases]

    await store.insert_run(
        run_id=payload.runId,
        dataset_id=payload.datasetId,
        name=payload.name or dataset.get("name") or "",
        config=config,
        total=len(cases),
        created_by=payload.userId,
    )
    created = await store.get_run(payload.runId)
    if created is None:
        raise ApiError(60002, "评测运行创建失败")

    model_client, judge_client = _clients_for(settings, payload.runConfig.modelRuntime, client)
    _schedule(
        payload.runId,
        store=store,
        client=model_client,
        judge_client=judge_client,
        settings=settings,
    )
    logger.info(
        "eval_run_created",
        extra={
            "event": "eval_run_created",
            "runId": payload.runId,
            "datasetId": payload.datasetId,
            "total": len(cases),
            "concurrency": config["concurrency"],
        },
    )
    return _created_payload(created)


async def execute_run(
    run_id: str,
    *,
    store: EvalStore,
    client: DeepSeekClient,
    settings: Settings,
    judge_client: DeepSeekClient | None = None,
    cancel_event: asyncio.Event | None = None,
) -> None:
    """后台执行入口；单例失败不中断整体，取消时保留已完成结果。"""

    event = cancel_event or asyncio.Event()
    run = await store.get_run(run_id)
    if run is None or run.status != "pending":
        return
    await store.mark_running(run_id)

    config = run.config or {}
    concurrency = max(1, min(int(config.get("concurrency") or 1), settings.eval.max_concurrency))
    top_k = int((config.get("retrieval") or {}).get("rerankTopK") or settings.eval.top_k)
    model = str(config.get("model") or settings.default_model)
    judge_model = str(config.get("judgeModel") or model)
    max_tokens = int(config.get("maxTokens") or settings.eval.answer_max_tokens)
    engine = str((config.get("retrieval") or {}).get("engine") or "lexical")
    retrieval_only = bool(config.get("retrievalOnly"))
    kind = str(config.get("kind") or "standard")

    cases = await store.list_cases(run.dataset_id)
    max_cases = int(config.get("maxCases") or 0)
    if max_cases > 0:
        cases = cases[:max_cases]
    retry_ids = config.get("retryCaseIds")
    if isinstance(retry_ids, list):
        allowed = {str(item) for item in retry_ids}
        cases = [case for case in cases if case.id in allowed]
    total = len(cases)

    existing = await store.list_results(run_id)
    selected_ids = {case.id for case in cases}
    done_success = {row.case_id for row in existing if row.status == "success" and row.case_id in selected_ids}
    succeeded = sum(1 for row in existing if row.status == "success" and row.case_id in selected_ids)
    failed = sum(
        1 for row in existing if row.status in ("failed", "judge_failed") and row.case_id in selected_ids
    )
    completed = sum(1 for row in existing if row.status != "skipped" and row.case_id in selected_ids)

    semaphore = asyncio.Semaphore(concurrency)
    database = get_database()
    cache = get_judge_cache()
    counters = {"succeeded": succeeded, "failed": failed, "completed": completed}
    rerank_samples: list[int] = []

    async def handle(case: EvalCase) -> None:
        async with semaphore:
            if event.is_set() or case.id in done_success:
                return
            try:
                result = await asyncio.wait_for(
                    _process_case(
                        case,
                        config=config,
                        top_k=top_k,
                        model=model,
                        judge_model=judge_model,
                        max_tokens=max_tokens,
                        client=client,
                        judge_client=judge_client or client,
                        settings=settings,
                        cache=cache,
                        database=database,
                        retrieval_only=retrieval_only,
                        engine=engine,
                    ),
                    timeout=settings.eval.case_timeout_s,
                )
            except asyncio.TimeoutError:
                result = _failed_result("20011", "评测单例超时")
                logger.warning(
                    "eval_case_timeout",
                    extra={"event": "eval_case_timeout", "runId": run_id, "caseId": case.id},
                )
            except LLMError as exc:
                result = _failed_result(str(exc.code), exc.message)
            except DatabaseUnavailable as exc:
                result = _failed_result("20011", f"数据库不可用: {exc}")
            except Exception as exc:  # noqa: BLE001 - 单例失败不中断整体
                logger.exception("eval_case_failed", extra={"event": "eval_case_failed", "caseId": case.id})
                result = _failed_result("20011", str(exc)[:200])

            result["id"] = ulid()
            try:
                await store.upsert_result(run_id, case.id, result)
            except DatabaseUnavailable:
                logger.warning(
                    "eval_result_write_failed",
                    extra={"event": "eval_result_write_failed", "runId": run_id, "caseId": case.id},
                )
                return

            counters["completed"] += 1
            if result["status"] == "success":
                counters["succeeded"] += 1
                if result.get("rerank_ms"):
                    rerank_samples.append(int(result["rerank_ms"]))
            else:
                counters["failed"] += 1
            progress = int(counters["completed"] / total * 100) if total else 100
            try:
                await store.update_progress(
                    run_id,
                    succeeded=counters["succeeded"],
                    failed=counters["failed"],
                    progress=progress,
                )
            except DatabaseUnavailable:
                pass

    if cases:
        # gather 保证取消时也已收集全部任务结果，避免悬挂
        await asyncio.gather(*(handle(case) for case in cases), return_exceptions=True)

    current = await store.get_run(run_id)
    if current is not None and current.status == "cancelled":
        logger.info(
            "eval_run_cancelled_finished",
            extra={"event": "eval_run_cancelled_finished", "runId": run_id},
        )
        return

    rows = await store.list_results(run_id)
    # 逐例 update_progress 可能因瞬时数据库异常被跳过，收尾前按落库行数校正计数
    final_succeeded = sum(1 for row in rows if row.status == "success")
    final_failed = sum(1 for row in rows if row.status != "success")
    try:
        await store.update_progress(
            run_id,
            succeeded=final_succeeded,
            failed=final_failed,
            progress=100,
        )
    except DatabaseUnavailable:
        pass
    metrics = aggregate_metrics(
        [_result_for_metrics(row) for row in rows],
        settings.eval.cost_per_token,
    )
    # rerank 耗时无独立落库列，取本次进程内的成功单例样本，恢复执行的运行可能为空
    if rerank_samples:
        metrics["rerankP95"] = percentile(rerank_samples, 0.95) or 0.0
    if kind == "regression":
        # 局部导入避免 eval 模块间循环依赖
        from agenthub_ai.eval.regression import finalize_regression

        metrics = await finalize_regression(
            run_id,
            metrics=metrics,
            store=store,
            settings=settings,
        )
    await store.finish_run(run_id, status="completed", metrics=metrics)
    logger.info(
        "eval_run_completed",
        extra={
            "event": "eval_run_completed",
            "runId": run_id,
            "total": total,
            "succeeded": counters["succeeded"],
            "failed": counters["failed"],
            "recall": metrics.get("recall"),
            "faithfulness": metrics.get("faithfulness"),
        },
    )


async def _process_case(
    case: EvalCase,
    *,
    config: dict[str, Any],
    top_k: int,
    model: str,
    judge_model: str,
    max_tokens: int,
    client: DeepSeekClient,
    settings: Settings,
    cache: JudgeCache,
    database: MySqlDatabase,
    judge_client: DeepSeekClient | None = None,
    retrieval_only: bool = False,
    engine: str = "lexical",
) -> dict[str, Any]:
    started = time.perf_counter()
    kb_ids = case.kb_ids or [str(item) for item in config.get("kbIds") or []]
    if retrieval_only:
        return await _process_retrieval_case(
            case,
            kb_ids=kb_ids,
            top_k=top_k,
            engine=engine,
            settings=settings,
            database=database,
        )
    chunks = await retrieve(
        case.question,
        kb_ids,
        top_k=top_k,
        database=database,
    )
    context = build_context(chunks)
    chunk_ids = [chunk.chunk_id for chunk in chunks]

    answer, first_token_ms, tokens_in, tokens_out = await _generate(
        case.question,
        context,
        client=client,
        model=model,
        max_tokens=max_tokens,
    )
    if not answer.strip():
        raise LLMError("模型未返回任何内容", code=90001, retryable=True)

    citations = extract_citations(answer, chunk_ids)
    recall = recall_at_k(chunk_ids, case.relevant_chunk_ids)
    mrr = reciprocal_rank(chunk_ids, case.relevant_chunk_ids)

    base: dict[str, Any] = {
        "status": "success",
        "retrieved": [chunk.to_dict() for chunk in chunks],
        "answer": answer,
        "citations": citations,
        "recall": recall,
        "mrr": mrr,
        "faithfulness": None,
        "relevancy": None,
        "context_precision": None,
        "latency_ms": int((time.perf_counter() - started) * 1000),
        "first_token_ms": first_token_ms,
        "tokens_in": tokens_in,
        "tokens_out": tokens_out,
        "judge_failed": False,
        "error_code": None,
    }

    try:
        outcome = await judge_case(
            case.question,
            answer,
            context,
            [chunk.content for chunk in chunks],
            client=judge_client or client,
            model=judge_model,
            settings=settings,
            cache=cache,
        )
    except JudgeError as exc:
        logger.warning(
            "eval_judge_failed",
            extra={"event": "eval_judge_failed", "caseId": case.id, "reason": str(exc)[:120]},
        )
        base.update({"status": "judge_failed", "judge_failed": True, "error_code": "60001"})
        return base

    base.update(
        {
            "faithfulness": outcome.faithfulness,
            "relevancy": outcome.relevancy,
            "context_precision": outcome.context_precision,
            "latency_ms": int((time.perf_counter() - started) * 1000),
        }
    )
    return base


async def _process_retrieval_case(
    case: EvalCase,
    *,
    kb_ids: list[str],
    top_k: int,
    engine: str,
    settings: Settings,
    database: MySqlDatabase,
) -> dict[str, Any]:
    """仅检索单例：只算召回指标，不调用生成与 judge（docs/04 §10.10）。"""

    started = time.perf_counter()
    rerank_ms = 0
    if engine == "pipeline":
        chunks, rerank_ms = await _retrieve_pipeline(
            case.question,
            kb_ids,
            top_k=top_k,
            settings=settings,
            database=database,
        )
    else:
        chunks = await retrieve(case.question, kb_ids, top_k=top_k, database=database)

    chunk_ids = [chunk.chunk_id for chunk in chunks]
    return {
        "status": "success",
        "retrieved": [chunk.to_dict() for chunk in chunks],
        "answer": "",
        "citations": [],
        "recall": recall_at_k(chunk_ids, case.relevant_chunk_ids),
        "mrr": reciprocal_rank(chunk_ids, case.relevant_chunk_ids),
        "faithfulness": None,
        "relevancy": None,
        "context_precision": None,
        "latency_ms": int((time.perf_counter() - started) * 1000),
        "first_token_ms": 0,
        "tokens_in": 0,
        "tokens_out": 0,
        "judge_failed": False,
        "error_code": None,
        "rerank_ms": rerank_ms,
    }


async def _retrieve_pipeline(
    question: str,
    kb_ids: list[str],
    *,
    top_k: int,
    settings: Settings,
    database: MySqlDatabase,
) -> tuple[list[RetrievedChunk], int]:
    """调用真实 RAG 召回链路，返回 reranked 切片列表与 rerank 耗时。"""

    from dataclasses import replace

    from agenthub_ai.rag.deps import get_bm25, get_embedder, get_qdrant
    from agenthub_ai.rag.retrieve.service import retrieve as rag_retrieve
    from agenthub_ai.runtime.nodes import build_retrieval_options

    options = replace(build_retrieval_options(settings.retrieval), rerank_top_k=top_k)
    result = await rag_retrieve(
        question,
        kb_ids,
        top_k=top_k,
        options=options,
        database=database,
        embedder=get_embedder(),
        qdrant=get_qdrant(),
        bm25=get_bm25(),
        llm=None,
        history=[],
    )
    chunks = [
        RetrievedChunk(
            chunk_id=hit.chunk_id,
            doc_id=hit.doc_id,
            kb_id="",
            content=hit.snippet,
            score=float(hit.score),
            rank=index,
        )
        for index, hit in enumerate(result.reranked, start=1)
    ]
    return chunks, int(result.timings.get("rerank") or 0)


async def _generate(
    question: str,
    context: str,
    *,
    client: DeepSeekClient,
    model: str,
    max_tokens: int,
) -> tuple[str, int, int, int]:
    """流式生成答案，同时记录首 token 延迟与用量。"""

    if context:
        user_prompt = (
            "请仅依据以下上下文回答问题，并在关键结论后用 [编号] 标注来源；"
            "上下文不足时请回答“未找到相关信息”，不要编造。\n\n"
            f"<context>\n{context}\n</context>\n\n问题：{question}"
        )
    else:
        user_prompt = (
            "未检索到与问题相关的资料，请直接回答“未找到相关信息”，不要编造。\n\n"
            f"问题：{question}"
        )
    messages = [
        {"role": "system", "content": "你是严谨的中文知识库问答助手。"},
        {"role": "user", "content": user_prompt},
    ]

    started = time.perf_counter()
    parts: list[str] = []
    first_token_ms = 0
    tokens_in = 0
    tokens_out = 0
    async for chunk in client.stream_chat(
        messages,
        model=model,
        max_tokens=max_tokens,
        temperature=0.2,
    ):
        if chunk.delta and first_token_ms == 0:
            first_token_ms = int((time.perf_counter() - started) * 1000)
        if chunk.input_tokens is not None:
            tokens_in = chunk.input_tokens
        if chunk.output_tokens is not None:
            tokens_out = chunk.output_tokens
        if chunk.delta:
            parts.append(chunk.delta)
    return "".join(parts), first_token_ms, tokens_in, tokens_out


def _failed_result(error_code: str, message: str) -> dict[str, Any]:
    return {
        "status": "failed",
        "retrieved": [],
        "answer": "",
        "citations": [],
        "recall": None,
        "mrr": None,
        "faithfulness": None,
        "relevancy": None,
        "context_precision": None,
        "latency_ms": 0,
        "first_token_ms": 0,
        "tokens_in": 0,
        "tokens_out": 0,
        "judge_failed": False,
        "error_code": error_code,
        "error_message": message,
    }


def _result_for_metrics(row: EvalResultRow) -> dict[str, Any]:
    return {
        "recall": row.recall,
        "mrr": row.mrr,
        "faithfulness": row.faithfulness,
        "relevancy": row.relevancy,
        "contextPrecision": row.context_precision,
        "retrievedCount": row.retrieved_count,
        "answer": row.answer,
        "citations": row.citations,
        "firstTokenMs": row.first_token_ms,
        "latencyMs": row.latency_ms,
        "tokensIn": row.tokens_in,
        "tokensOut": row.tokens_out,
    }


async def get_run_detail(run_id: str, *, store: EvalStore) -> dict[str, Any]:
    run = await store.get_run(run_id)
    if run is None:
        raise ApiError(60004, "评测运行不存在")
    return run_detail(run)


async def cancel_run(run_id: str, *, store: EvalStore) -> dict[str, Any]:
    run = await store.get_run(run_id)
    if run is None:
        raise ApiError(60004, "评测运行不存在")
    if run.status in _TERMINAL_STATUSES:
        raise ApiError(60004)

    session = _sessions.get(run_id)
    if session is not None:
        session.cancel_event.set()
    await store.cancel_run(run_id)
    logger.info("eval_run_cancelled", extra={"event": "eval_run_cancelled", "runId": run_id})
    return {"status": "cancelled"}


async def retry_failed(
    source_run_id: str,
    payload: EvalRetryFailedRequest,
    *,
    store: EvalStore,
    client: DeepSeekClient,
    settings: Settings,
) -> dict[str, Any]:
    existing = await store.get_run(payload.newRunId)
    if existing is not None:
        return {"newRunId": existing.id, "total": existing.total, "status": existing.status}

    source = await store.get_run(source_run_id)
    if source is None:
        raise ApiError(60004, "评测运行不存在")

    failed_rows = await store.list_failed_results(source_run_id)
    failed_ids = [row.case_id for row in failed_rows]
    cases = await store.list_cases(source.dataset_id)
    available = {case.id for case in cases}
    retry_ids = [case_id for case_id in failed_ids if case_id in available]

    config = dict(source.config or {})
    config["retryCaseIds"] = retry_ids
    await store.insert_run(
        run_id=payload.newRunId,
        dataset_id=source.dataset_id,
        name=f"{source.name}-重跑失败",
        config=config,
        total=len(retry_ids),
        created_by=source.created_by,
    )
    model_client, judge_client = _clients_for(settings, payload.modelRuntime, client)
    _schedule(
        payload.newRunId,
        store=store,
        client=model_client,
        judge_client=judge_client,
        settings=settings,
    )
    logger.info(
        "eval_run_retry_created",
        extra={
            "event": "eval_run_retry_created",
            "runId": source_run_id,
            "newRunId": payload.newRunId,
            "total": len(retry_ids),
        },
    )
    return {"newRunId": payload.newRunId, "total": len(retry_ids), "status": "pending"}
