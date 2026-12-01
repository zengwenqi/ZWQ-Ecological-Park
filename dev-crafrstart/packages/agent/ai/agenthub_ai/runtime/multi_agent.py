"""多智能体协作：规划者 → 并行执行者 → 聚合者（docs/04 §3.11）。

团队图仅替换深路径的「检索 + 生成」阶段：规划者把问题拆成可并行子任务，
执行者并发检索与作答（非流式，避免 token 交错），聚合者是唯一流式输出节点，
因此 SSE token/citation 契约与单 agent 完全一致。
"""

from __future__ import annotations

import asyncio
import json
import logging
import re
import time
from typing import Any

from agenthub_ai.llm.deepseek import LLMError
from agenthub_ai.rag.pack import pack_context
from agenthub_ai.rag.retrieve.service import Hit, retrieve
from agenthub_ai.runtime.nodes import (
    _EMPTY_CONTEXT_RULE,
    _KNOWLEDGE_RULES,
    RuntimeContext,
    _merge_usage,
    _stream_answer,
    build_retrieval_options,
)
from agenthub_ai.runtime.state import AgentState

logger = logging.getLogger(__name__)

_PLANNER_PROMPT = """你是任务规划者。请把用户问题拆分为最多 {max_subtasks} 个可并行执行的子任务。
只输出一个 JSON 对象，不要输出解释，格式：
{{"subtasks":[{{"title":"不超过20字的标题","instruction":"可独立执行的完整问句","kbNeeded":true}}]}}
规则：
1. 问题简单时只输出 1 个子任务；
2. 子任务之间不要重复，合并后应覆盖原问题的全部要点；
3. kbNeeded 表示该子任务是否需要检索知识库。""".strip()

_EXECUTOR_PROMPT = """原始问题：{question}

【子任务】{title}
{instruction}

请只回答该子任务范围内的内容，先给结论再给依据；仅当使用 <context> 内容时在句末标注 [n]，编号必须来自 <context>。""".strip()

_AGGREGATOR_PROMPT = """原始问题：{question}

以下是并行子任务的结论：
{subtasks}

请综合为最终回答：先给结论，再给依据；合并重复内容，不要提及子任务拆分或并行过程；
引用编号必须使用 <context> 中的全局编号。""".strip()

_MAX_TITLE_CHARS = 40
_MAX_INSTRUCTION_CHARS = 300
_SENTENCE_SPLIT = re.compile(r"[；;。\n?？!！]")
_CITATION_PATTERN = re.compile(r"\[(\d+)\]")


def _usage(completion: Any) -> dict[str, int]:
    return {
        "inputTokens": int(getattr(completion, "input_tokens", 0) or 0),
        "outputTokens": int(getattr(completion, "output_tokens", 0) or 0),
        "cost": 0,
    }


def _history_slice(state: AgentState, turns: int = 4) -> list[dict[str, str]]:
    return [dict(item) for item in (state.get("history") or [])[-turns:]]


def _planner_messages(state: AgentState, max_subtasks: int) -> list[dict[str, str]]:
    messages = [dict(item) for item in (state.get("messages") or [])]
    if not messages:
        messages = [{"role": "system", "content": state.get("system_prompt") or ""}]
    messages.append({"role": "user", "content": _PLANNER_PROMPT.format(max_subtasks=max_subtasks)})
    return messages


def _parse_plan(text: str, max_subtasks: int) -> list[dict[str, Any]]:
    """解析规划者输出；非法 JSON 或字段缺失返回空列表，由调用方回退规则切分。"""

    start = text.find("{")
    end = text.rfind("}")
    if start < 0 or end <= start:
        return []
    try:
        payload = json.loads(text[start : end + 1])
    except json.JSONDecodeError:
        return []
    raw_items = payload.get("subtasks") if isinstance(payload, dict) else None
    if not isinstance(raw_items, list):
        return []

    subtasks: list[dict[str, Any]] = []
    for item in raw_items:
        if not isinstance(item, dict):
            continue
        title = str(item.get("title") or "").strip()
        instruction = str(item.get("instruction") or "").strip()
        if not instruction:
            continue
        title = (title or instruction)[:_MAX_TITLE_CHARS]
        subtasks.append(
            {
                "index": len(subtasks) + 1,
                "title": title,
                "instruction": instruction[:_MAX_INSTRUCTION_CHARS],
                "kbNeeded": bool(item.get("kbNeeded", True)),
            }
        )
        if len(subtasks) >= max_subtasks:
            break
    return subtasks


def _rule_split(question: str, max_subtasks: int) -> list[dict[str, Any]]:
    """规则兜底：按句末标点切分，超限时把尾部合并，最多 max_subtasks 个子任务。"""

    segments = [item.strip() for item in _SENTENCE_SPLIT.split(question) if len(item.strip()) >= 2]
    if not segments:
        segments = [question.strip() or "回答用户问题"]
    if len(segments) > max_subtasks:
        head = segments[: max_subtasks - 1]
        head.append("；".join(segments[max_subtasks - 1 :]))
        segments = head
    return [
        {
            "index": index,
            "title": f"子任务{index}",
            "instruction": segment,
            "kbNeeded": True,
        }
        for index, segment in enumerate(segments, start=1)
    ]


async def planner_node(state: AgentState, ctx: RuntimeContext) -> dict[str, Any]:
    """调用规划者模型拆分子任务；超时、异常或非法输出回退规则切分。"""

    cfg = ctx.settings.multi_agent
    started = time.perf_counter()
    usage = {"inputTokens": 0, "outputTokens": 0, "cost": 0}
    subtasks: list[dict[str, Any]] = []
    method = "rule"
    reason = ""

    try:
        async with asyncio.timeout(cfg.planner_timeout_s):
            completion = await ctx.client.complete_chat(
                _planner_messages(state, cfg.max_subtasks),
                model=ctx.model,
                max_tokens=cfg.planner_max_tokens,
                temperature=0.0,
                timeout_s=cfg.planner_timeout_s,
            )
        usage = _usage(completion)
        subtasks = _parse_plan(completion.text, cfg.max_subtasks)
        if subtasks:
            method = "llm"
        else:
            reason = "invalid_plan"
    except TimeoutError:
        reason = "timeout"
        logger.warning(
            "multi_agent_planner_timeout",
            extra={
                "event": "multi_agent_planner_timeout",
                "nodeName": "planner",
                "timeoutS": cfg.planner_timeout_s,
            },
        )
    except LLMError as exc:
        reason = "llm_error"
        logger.warning(
            "multi_agent_planner_failed",
            extra={
                "event": "multi_agent_planner_failed",
                "nodeName": "planner",
                "code": exc.code,
                "retryable": exc.retryable,
            },
        )
    except Exception:
        reason = "unexpected"
        logger.exception(
            "multi_agent_planner_failed",
            extra={"event": "multi_agent_planner_failed", "nodeName": "planner"},
        )

    if not subtasks:
        subtasks = _rule_split(state.get("question") or "", cfg.max_subtasks)

    stats = {
        "plannerMethod": method,
        "plannerReason": reason,
        "subtaskCount": len(subtasks),
        "durationMs": int((time.perf_counter() - started) * 1000),
    }
    logger.info(
        "multi_agent_plan",
        extra={"event": "multi_agent_plan", "nodeName": "planner", **stats},
    )
    return {
        "subtasks": subtasks,
        "agent_stats": {**(state.get("agent_stats") or {}), "planner": stats},
        "usage": _merge_usage(state.get("usage"), usage),
    }


async def executors_node(state: AgentState, ctx: RuntimeContext) -> dict[str, Any]:
    """并发执行子任务；单条失败只标记该子任务，不阻断整体。"""

    cfg = ctx.settings.multi_agent
    subtasks = list(state.get("subtasks") or [])
    started = time.perf_counter()
    semaphore = asyncio.Semaphore(cfg.max_subtasks)

    async def _guarded(subtask: dict[str, Any]) -> dict[str, Any]:
        async with semaphore:
            return await _run_subtask(subtask, state, ctx)

    results = await asyncio.gather(*(_guarded(item) for item in subtasks)) if subtasks else []

    usage = {"inputTokens": 0, "outputTokens": 0, "cost": 0}
    for item in results:
        usage = _merge_usage(usage, item.get("usage"))
    succeeded = sum(1 for item in results if item.get("status") == "success")
    stats = {
        "subtaskCount": len(results),
        "succeeded": succeeded,
        "failed": len(results) - succeeded,
        "durationMs": int((time.perf_counter() - started) * 1000),
    }
    logger.info(
        "multi_agent_executors_end",
        extra={
            "event": "multi_agent_executors_end",
            "nodeName": "executors",
            **stats,
            "statuses": [item.get("status") for item in results],
        },
    )
    return {
        "subtask_results": results,
        "agent_stats": {**(state.get("agent_stats") or {}), "executors": stats},
        "usage": _merge_usage(state.get("usage"), usage),
    }


async def _run_subtask(
    subtask: dict[str, Any],
    state: AgentState,
    ctx: RuntimeContext,
) -> dict[str, Any]:
    cfg = ctx.settings.multi_agent
    started = time.perf_counter()
    hits: list[Hit] = []
    retrieval_stats: dict[str, Any] = {"skipped": "not_needed"}

    if subtask.get("kbNeeded", True):
        hits, retrieval_stats = await _retrieve(
            str(subtask.get("instruction") or ""),
            state,
            ctx,
        )
    packed = _pack_context(hits, ctx)
    messages = _executor_messages(state, subtask, packed.block)

    answer = ""
    status = "success"
    reason = ""
    usage = {"inputTokens": 0, "outputTokens": 0, "cost": 0}
    try:
        async with asyncio.timeout(cfg.executor_timeout_s):
            completion = await ctx.client.complete_chat(
                messages,
                model=ctx.model,
                max_tokens=cfg.executor_max_tokens,
                temperature=ctx.temperature,
                timeout_s=cfg.executor_timeout_s,
            )
        answer = (completion.text or "").strip()
        usage = _usage(completion)
        if not answer:
            status = "failed"
            reason = "empty_answer"
    except TimeoutError:
        status = "timeout"
        reason = "timeout"
        logger.warning(
            "multi_agent_executor_timeout",
            extra={
                "event": "multi_agent_executor_timeout",
                "nodeName": "executors",
                "subtaskIndex": subtask.get("index"),
                "timeoutS": cfg.executor_timeout_s,
            },
        )
    except LLMError as exc:
        status = "failed"
        reason = exc.message[:120]
        logger.warning(
            "multi_agent_executor_failed",
            extra={
                "event": "multi_agent_executor_failed",
                "nodeName": "executors",
                "subtaskIndex": subtask.get("index"),
                "code": exc.code,
            },
        )
    except Exception:
        status = "failed"
        reason = "unexpected"
        logger.exception(
            "multi_agent_executor_failed",
            extra={"event": "multi_agent_executor_failed", "nodeName": "executors", "subtaskIndex": subtask.get("index")},
        )

    return {
        "index": subtask.get("index") or 0,
        "title": subtask.get("title") or "",
        "instruction": subtask.get("instruction") or "",
        "kbNeeded": bool(subtask.get("kbNeeded", True)),
        "status": status,
        "reason": reason,
        "answer": answer,
        "citations": [citation.event_payload() for citation in packed.citations],
        "hits": hits,
        "retrievalStats": retrieval_stats,
        "usage": usage,
        "durationMs": int((time.perf_counter() - started) * 1000),
    }


def _pack_context(hits: list[Hit], ctx: RuntimeContext):
    """统一装箱入口：表格理解开关与深路径保持一致（docs/04 §7.20）。"""

    mm = ctx.settings.multimodal
    return pack_context(
        hits,
        table_enabled=mm.table_enabled,
        table_min_rows=mm.table_min_rows,
        table_max_rows=mm.table_max_rows,
        table_cell_max_chars=mm.table_cell_max_chars,
        table_max_chars=mm.table_max_chars,
    )


async def _retrieve(
    query: str,
    state: AgentState,
    ctx: RuntimeContext,
) -> tuple[list[Hit], dict[str, Any]]:
    """子任务独立检索；无知识库、依赖缺失或异常时降级为空上下文。"""

    kb_ids = list(state.get("kb_ids") or [])
    if not kb_ids:
        return [], {"skipped": "no_kb"}
    if any(item is None for item in (ctx.database, ctx.embedder, ctx.qdrant, ctx.bm25)):
        return [], {"skipped": "deps_unavailable"}

    cfg = ctx.settings.retrieval
    history = [
        str(item.get("content") or "")
        for item in state.get("history") or []
        if item.get("role") == "user" and str(item.get("content") or "").strip()
    ]
    started = time.perf_counter()
    try:
        result = await retrieve(
            query,
            kb_ids,
            top_k=cfg.rerank_top_k,
            options=build_retrieval_options(cfg),
            database=ctx.database,
            embedder=ctx.embedder,
            qdrant=ctx.qdrant,
            bm25=ctx.bm25,
            llm=ctx.client if cfg.decompose_llm_enabled or cfg.rewrite_llm_enabled else None,
            history=history,
        )
    except Exception:
        logger.exception(
            "multi_agent_retrieve_failed",
            extra={"event": "multi_agent_retrieve_failed", "nodeName": "executors", "kbCount": len(kb_ids)},
        )
        return [], {"skipped": "failed"}

    return list(result.reranked), {
        "rerankedCount": len(result.reranked),
        "degraded": list(result.degraded),
        "durationMs": int((time.perf_counter() - started) * 1000),
    }


def _executor_messages(
    state: AgentState,
    subtask: dict[str, Any],
    block: str,
) -> list[dict[str, str]]:
    extra = f"{_KNOWLEDGE_RULES}\n\n{block}" if block else _EMPTY_CONTEXT_RULE
    system = f"{state.get('system_prompt') or ''}\n\n{extra}".strip()
    messages = [{"role": "system", "content": system}]
    messages.extend(_history_slice(state))
    messages.append(
        {
            "role": "user",
            "content": _EXECUTOR_PROMPT.format(
                question=state.get("question") or "",
                title=subtask.get("title") or "",
                instruction=subtask.get("instruction") or "",
            ),
        }
    )
    return messages


def _renumber(answer: str, local: list[dict[str, Any]], global_citations: list[dict[str, Any]]) -> str:
    """把子任务内部的 [n] 按 chunkId 映射到全局引用编号，无法映射的标记丢弃。"""

    global_by_chunk = {str(item.get("chunkId") or ""): int(item.get("index") or 0) for item in global_citations}
    mapping = {
        int(item.get("index") or 0): global_by_chunk[str(item.get("chunkId") or "")]
        for item in local
        if str(item.get("chunkId") or "") in global_by_chunk
    }

    def _replace(match: re.Match[str]) -> str:
        target = mapping.get(int(match.group(1)))
        return f"[{target}]" if target else ""

    return _CITATION_PATTERN.sub(_replace, answer)


async def aggregator_node(state: AgentState, ctx: RuntimeContext) -> dict[str, Any]:
    """汇总子任务结论并唯一流式输出；引用在 token 之前按全局编号统一发射。"""

    cfg = ctx.settings.multi_agent
    results = list(state.get("subtask_results") or [])
    hits = [hit for item in results for hit in item.get("hits") or []]
    packed = _pack_context(hits, ctx)
    global_payloads = [citation.event_payload() for citation in packed.citations]
    for payload in global_payloads:
        await ctx.sink.emit("citation", payload)

    lines: list[str] = []
    for item in results:
        if item.get("status") != "success" or not item.get("answer"):
            continue
        answer = _renumber(str(item.get("answer") or ""), item.get("citations") or [], global_payloads)
        lines.append(f"{item.get('title')}：{answer}")
    summary_text = "\n".join(f"{index}. {line}" for index, line in enumerate(lines, start=1)) or "（无可用子任务结论）"

    extra = f"{_KNOWLEDGE_RULES}\n\n{packed.block}" if packed.block else _EMPTY_CONTEXT_RULE
    system = f"{state.get('system_prompt') or ''}\n\n{extra}".strip()
    messages = [{"role": "system", "content": system}]
    messages.extend(_history_slice(state))
    messages.append(
        {
            "role": "user",
            "content": _AGGREGATOR_PROMPT.format(
                question=state.get("question") or "",
                subtasks=summary_text,
            ),
        }
    )

    answer, finish_reason, usage, _ = await _stream_answer(
        messages,
        ctx,
        node_name="aggregator",
        max_tokens=cfg.aggregate_max_tokens,
    )

    retrieval_stats = {
        "subtaskCount": len(results),
        "mergedHitCount": len(hits),
        "citationCount": len(packed.citations),
        "skipped": packed.skipped,
        "degraded": sorted(
            {
                str(item)
                for result in results
                for item in (result.get("retrievalStats") or {}).get("degraded") or []
            }
        ),
    }
    stats = {
        "citationCount": len(packed.citations),
        "answerSourceCount": len(lines),
        "finishReason": finish_reason,
    }
    logger.info(
        "multi_agent_aggregate_end",
        extra={"event": "multi_agent_aggregate_end", "nodeName": "aggregator", **stats},
    )
    return {
        "answer": answer,
        "finish_reason": finish_reason,
        "retrieved": [
            {
                "chunkId": citation.chunk_id,
                "parentId": citation.parent_id,
                "docId": citation.doc_id,
                "score": round(citation.score, 3),
            }
            for citation in packed.citations
        ],
        "citations": [citation.event_payload() for citation in packed.citations],
        "context_block": packed.block,
        "retrieval_stats": retrieval_stats,
        "agent_stats": {**(state.get("agent_stats") or {}), "aggregator": stats},
        "usage": _merge_usage(state.get("usage"), usage),
    }
