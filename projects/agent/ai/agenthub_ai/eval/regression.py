"""检索质量自动回归：定时执行检索口径评测并与基线对比（docs/04 §10.10）。

回归运行复用评测表与运行器：`kind=regression` + `retrievalOnly` + `engine=pipeline`，
只计算召回指标，不触发生成与 judge，因此无需模型密钥。
"""

from __future__ import annotations

import asyncio
import logging
from contextlib import suppress
from typing import Any

from agenthub_ai.api.schemas import (
    EvalRegressionRequest,
    EvalRetrievalConfig,
    EvalRunConfig,
    EvalRunCreateRequest,
)
from agenthub_ai.eval.runner import create_run
from agenthub_ai.eval.store import EvalRunRow, EvalStore, run_timestamps
from agenthub_ai.infra.errors import ApiError
from agenthub_ai.infra.ids import ulid
from agenthub_ai.settings import RegressionSettings, Settings, get_settings

logger = logging.getLogger(__name__)

REGRESSION_KIND = "regression"
# 空召回率较基线上升超过该阈值时给出告警（不阻断）
_EMPTY_RATE_WARN = 0.05
_TERMINAL_STATUSES = ("completed", "failed", "cancelled")
# 单次回归等待上限，避免调度任务被异常运行长期占用
_WAIT_TIMEOUT_S = 3600


def _as_float(value: Any) -> float | None:
    if value is None:
        return None
    try:
        return float(value)
    except (TypeError, ValueError):
        return None


def compare_with_baseline(
    current: dict[str, Any],
    baseline: dict[str, Any] | None,
    *,
    settings: RegressionSettings,
    baseline_run_id: str | None = None,
) -> dict[str, Any]:
    """纯函数门禁对比：绝对目标优先，其次校验相对基线回退幅度。

    verdict 取值 baseline（无基线，建立首个基线）、pass、warn、fail。
    """

    if not baseline:
        return {"baselineRunId": baseline_run_id, "verdict": "baseline", "items": []}

    items: list[dict[str, Any]] = []

    def add_quality(metric: str, target: float) -> None:
        value = _as_float(current.get(metric))
        base = _as_float(baseline.get(metric))
        if value is None or base is None:
            return
        delta = round(value - base, 4)
        status = "pass"
        reason = ""
        if value < target:
            status = "fail"
            reason = f"{metric} 低于目标值 {target}"
        elif delta < -settings.regression_delta:
            status = "fail"
            reason = f"{metric} 较基线下降 {abs(delta):.4f}，超过 {settings.regression_delta}"
        items.append(
            {
                "metric": metric,
                "current": value,
                "baseline": base,
                "delta": delta,
                "status": status,
                "reason": reason,
            }
        )

    add_quality("recall", settings.target_recall)
    add_quality("mrr", settings.target_mrr)

    latency = _as_float(current.get("latencyP95"))
    if latency is not None:
        base_latency = _as_float(baseline.get("latencyP95"))
        delta = round(latency - base_latency, 1) if base_latency is not None else None
        over_budget = latency > settings.max_p95_ms
        items.append(
            {
                "metric": "latencyP95",
                "current": latency,
                "baseline": base_latency,
                "delta": delta,
                "status": "warn" if over_budget else "pass",
                "reason": f"P95 检索耗时超过预算 {settings.max_p95_ms}ms" if over_budget else "",
            }
        )

    empty_rate = _as_float(current.get("emptyRate"))
    base_empty = _as_float(baseline.get("emptyRate"))
    if empty_rate is not None and base_empty is not None:
        delta = round(empty_rate - base_empty, 4)
        worsened = delta > _EMPTY_RATE_WARN
        items.append(
            {
                "metric": "emptyRate",
                "current": empty_rate,
                "baseline": base_empty,
                "delta": delta,
                "status": "warn" if worsened else "pass",
                "reason": f"空召回率较基线上升 {delta:.4f}" if worsened else "",
            }
        )

    statuses = {item["status"] for item in items}
    if "fail" in statuses:
        verdict = "fail"
    elif "warn" in statuses:
        verdict = "warn"
    else:
        verdict = "pass"
    return {"baselineRunId": baseline_run_id, "verdict": verdict, "items": items}


async def select_baseline(
    *,
    store: EvalStore,
    dataset_id: str,
    run_id: str,
    explicit_id: str | None,
    settings: Settings,
) -> str | None:
    """基线优先顺序：请求/配置显式指定 > 同数据集最近一次完成的回归运行。"""

    if explicit_id:
        return explicit_id
    configured = settings.regression.baseline_run_id.strip()
    if configured:
        return configured
    rows = await store.list_regression_runs(
        dataset_id,
        limit=settings.regression.keep_runs,
        exclude_run_id=run_id,
    )
    for row in rows:
        if row.status == "completed" and row.metrics:
            return row.id
    return None


async def finalize_regression(
    run_id: str,
    *,
    metrics: dict[str, Any],
    store: EvalStore,
    settings: Settings,
) -> dict[str, Any]:
    """运行结束后计算门禁并写入 metrics.regression；任何异常只降级为无基线。"""

    try:
        run = await store.get_run(run_id)
        if run is None:
            return metrics
        explicit = str((run.config or {}).get("baselineRunId") or "").strip() or None
        baseline_id = await select_baseline(
            store=store,
            dataset_id=run.dataset_id,
            run_id=run_id,
            explicit_id=explicit,
            settings=settings,
        )
        baseline_metrics: dict[str, Any] | None = None
        if baseline_id:
            baseline_run = await store.get_run(baseline_id)
            if baseline_run is not None and baseline_run.metrics:
                baseline_metrics = baseline_run.metrics
            else:
                logger.warning(
                    "regression_baseline_missing",
                    extra={"event": "regression_baseline_missing", "runId": run_id, "baselineRunId": baseline_id},
                )
        comparison = compare_with_baseline(
            metrics,
            baseline_metrics,
            settings=settings.regression,
            baseline_run_id=baseline_id,
        )
    except Exception:  # noqa: BLE001 - 门禁失败不应影响运行完成
        logger.exception("regression_finalize_failed", extra={"event": "regression_finalize_failed", "runId": run_id})
        comparison = {"baselineRunId": None, "verdict": "baseline", "items": []}

    merged = dict(metrics)
    merged["regression"] = comparison
    logger.info(
        "regression_finalized",
        extra={
            "event": "regression_finalized",
            "runId": run_id,
            "verdict": comparison.get("verdict"),
            "baselineRunId": comparison.get("baselineRunId"),
        },
    )
    return merged


async def create_regression_run(
    payload: EvalRegressionRequest,
    *,
    store: EvalStore,
    client: Any,
    settings: Settings,
) -> dict[str, Any]:
    """创建一次检索质量回归运行；配置缺省值全部取自 regression 配置组。"""

    cfg = settings.regression
    dataset_id = (payload.datasetId or cfg.dataset_id).strip()
    if not dataset_id:
        raise ApiError(60007, "datasetId 不能为空")
    kb_ids = payload.kbIds if payload.kbIds is not None else list(cfg.kb_ids)
    top_k = int(payload.topK or cfg.top_k)
    baseline_id = (payload.baselineRunId or cfg.baseline_run_id or "").strip() or None

    request = EvalRunCreateRequest(
        traceId=payload.traceId,
        userId=payload.userId,
        runId=payload.runId,
        datasetId=dataset_id,
        name="检索质量回归",
        runConfig=EvalRunConfig(
            kbIds=kb_ids,
            retrieval=EvalRetrievalConfig(rerankTopK=top_k, engine="pipeline"),
            concurrency=max(1, min(cfg.concurrency, settings.eval.max_concurrency)),
            maxTokens=settings.eval.answer_max_tokens,
            maxCases=cfg.max_cases,
            retrievalOnly=True,
            kind=REGRESSION_KIND,
            baselineRunId=baseline_id,
        ),
    )
    created = await create_run(request, store=store, client=client, settings=settings)
    logger.info(
        "eval_regression_created",
        extra={
            "event": "eval_regression_created",
            "runId": payload.runId,
            "datasetId": dataset_id,
            "topK": top_k,
            "baselineRunId": baseline_id,
        },
    )
    return created


async def trend(*, store: EvalStore, dataset_id: str, limit: int = 10) -> list[dict[str, Any]]:
    """按时间倒序返回回归趋势，前端据此绘制召回/MRR/延迟走势。"""

    rows = await store.list_regression_runs(dataset_id, limit=max(1, min(limit, 100)))
    items: list[dict[str, Any]] = []
    for row in rows:
        items.append(_trend_item(row))
    return items


def _trend_item(row: EvalRunRow) -> dict[str, Any]:
    started_at, finished_at, created_at = run_timestamps(row)
    regression = (row.metrics or {}).get("regression") or {}
    return {
        "runId": row.id,
        "status": row.status,
        "total": row.total,
        "succeeded": row.succeeded,
        "failed": row.failed,
        "metrics": row.metrics,
        "verdict": regression.get("verdict"),
        "baselineRunId": regression.get("baselineRunId"),
        "startedAt": started_at,
        "finishedAt": finished_at,
        "createdAt": created_at,
    }


class RegressionScheduler:
    """进程内定时调度：按 initial_delay 首跑，之后按 interval 循环。"""

    def __init__(
        self,
        *,
        settings: Settings | None = None,
        store: EvalStore | None = None,
        client: Any | None = None,
    ) -> None:
        self._settings = settings or get_settings()
        self._store = store
        self._client = client
        self._task: asyncio.Task[None] | None = None

    @property
    def running(self) -> bool:
        return self._task is not None and not self._task.done()

    def start(self) -> None:
        cfg = self._settings.regression
        if not cfg.enabled or not cfg.dataset_id.strip():
            logger.info(
                "regression_scheduler_skipped",
                extra={"event": "regression_scheduler_skipped", "enabled": cfg.enabled},
            )
            return
        if self.running:
            return
        self._task = asyncio.create_task(self._loop(), name="regression-scheduler")
        logger.info(
            "regression_scheduler_started",
            extra={
                "event": "regression_scheduler_started",
                "datasetId": cfg.dataset_id,
                "intervalS": cfg.interval_s,
                "initialDelayS": cfg.initial_delay_s,
            },
        )

    async def stop(self) -> None:
        task = self._task
        self._task = None
        if task is None:
            return
        task.cancel()
        with suppress(asyncio.CancelledError):
            await task
        logger.info("regression_scheduler_stopped", extra={"event": "regression_scheduler_stopped"})

    async def run_once(self) -> dict[str, Any] | None:
        """执行一次回归并等待运行终态；供调度循环与手工触发复用。"""

        cfg = self._settings.regression
        dataset_id = cfg.dataset_id.strip()
        if not dataset_id:
            return None
        store = self._store or self._default_store()
        client = self._client or self._default_client()
        run_id = ulid()
        payload = EvalRegressionRequest(
            userId="system",
            runId=run_id,
            datasetId=dataset_id,
            kbIds=list(cfg.kb_ids) or None,
            topK=cfg.top_k,
            baselineRunId=cfg.baseline_run_id or None,
        )
        created = await create_regression_run(payload, store=store, client=client, settings=self._settings)
        await self._wait(store, run_id)
        return created

    async def _loop(self) -> None:
        cfg = self._settings.regression
        if cfg.initial_delay_s:
            await asyncio.sleep(cfg.initial_delay_s)
        while True:
            try:
                await self.run_once()
            except asyncio.CancelledError:
                raise
            except Exception:  # noqa: BLE001 - 单次失败不影响下一轮调度
                logger.exception("regression_scheduler_tick_failed", extra={"event": "regression_scheduler_tick_failed"})
            await asyncio.sleep(cfg.interval_s)

    async def _wait(self, store: EvalStore, run_id: str) -> None:
        deadline = asyncio.get_running_loop().time() + _WAIT_TIMEOUT_S
        while True:
            run = await store.get_run(run_id)
            if run is None or run.status in _TERMINAL_STATUSES:
                return
            if asyncio.get_running_loop().time() > deadline:
                logger.warning(
                    "regression_wait_timeout",
                    extra={"event": "regression_wait_timeout", "runId": run_id},
                )
                return
            await asyncio.sleep(1.0)

    def _default_store(self) -> EvalStore:
        from agenthub_ai.eval.store import MySqlEvalStore
        from agenthub_ai.infra.db import get_database

        return MySqlEvalStore(get_database())

    def _default_client(self) -> Any:
        from agenthub_ai.api.route import get_llm_client

        return get_llm_client()
