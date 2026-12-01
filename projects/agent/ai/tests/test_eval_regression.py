"""检索质量自动回归测试：门禁对比、基线选择、创建契约与调度开关（docs/04 §10.10）。"""

from __future__ import annotations

import asyncio
from datetime import datetime
from typing import Any

import pytest

from agenthub_ai.api.schemas import EvalRegressionRequest
from agenthub_ai.eval import regression, runner
from agenthub_ai.eval.metrics import aggregate_metrics, percentile
from agenthub_ai.eval.store import EvalCase, EvalRunRow
from agenthub_ai.infra.errors import ApiError
from agenthub_ai.settings import get_settings


def _settings(**overrides: Any) -> Any:
    base = get_settings().model_copy(deep=True)
    base.regression = base.regression.model_copy(update=overrides)
    return base


class FakeStore:
    def __init__(self, runs: list[EvalRunRow] | None = None) -> None:
        self.runs = {run.id: run for run in runs or []}

    async def get_run(self, run_id: str) -> EvalRunRow | None:
        return self.runs.get(run_id)

    async def list_regression_runs(
        self, dataset_id: str, *, limit: int, exclude_run_id: str = ""
    ) -> list[EvalRunRow]:
        rows = [
            run
            for run in self.runs.values()
            if run.dataset_id == dataset_id and run.id != exclude_run_id and run.status == "completed"
        ]
        rows.sort(key=lambda item: item.created_at or datetime.min, reverse=True)
        return rows[:limit]


def _run_row(
    run_id: str,
    *,
    metrics: dict[str, Any] | None = None,
    status: str = "completed",
    config: dict[str, Any] | None = None,
    dataset_id: str = "ds-1",
) -> EvalRunRow:
    return EvalRunRow(
        id=run_id,
        dataset_id=dataset_id,
        name="检索质量回归",
        status=status,
        config=config or {"kind": "regression", "retrievalOnly": True},
        total=2,
        succeeded=2,
        failed=0,
        progress=100,
        created_at=datetime(2026, 11, 3, 10, 0, 0),
        metrics=metrics,
    )


def _metrics(recall: float, mrr: float, *, latency_p95: float = 300.0, empty_rate: float = 0.0) -> dict[str, Any]:
    return {
        "recall": recall,
        "mrr": mrr,
        "latencyP95": latency_p95,
        "emptyRate": empty_rate,
    }


def test_compare_without_baseline_marks_baseline() -> None:
    result = regression.compare_with_baseline(
        _metrics(0.9, 0.8),
        None,
        settings=_settings().regression,
    )
    assert result["verdict"] == "baseline"
    assert result["items"] == []


def test_compare_pass_when_metrics_hold() -> None:
    result = regression.compare_with_baseline(
        _metrics(0.92, 0.82),
        _metrics(0.9, 0.8),
        settings=_settings().regression,
        baseline_run_id="base-1",
    )
    assert result["verdict"] == "pass"
    assert result["baselineRunId"] == "base-1"
    assert all(item["status"] == "pass" for item in result["items"])


def test_compare_fails_on_absolute_target() -> None:
    result = regression.compare_with_baseline(
        _metrics(0.5, 0.8),
        _metrics(0.5, 0.8),
        settings=_settings().regression,
    )
    assert result["verdict"] == "fail"
    recall_item = next(item for item in result["items"] if item["metric"] == "recall")
    assert recall_item["status"] == "fail"
    assert "目标值" in recall_item["reason"]


def test_compare_fails_on_regression_delta() -> None:
    result = regression.compare_with_baseline(
        _metrics(0.86, 0.78),
        _metrics(0.92, 0.82),
        settings=_settings().regression,
    )
    assert result["verdict"] == "fail"
    recall_item = next(item for item in result["items"] if item["metric"] == "recall")
    assert recall_item["delta"] == pytest.approx(-0.06)
    assert "较基线下降" in recall_item["reason"]


def test_compare_warns_on_latency_and_empty_rate() -> None:
    result = regression.compare_with_baseline(
        _metrics(0.9, 0.8, latency_p95=1200.0, empty_rate=0.2),
        _metrics(0.9, 0.8, latency_p95=300.0, empty_rate=0.0),
        settings=_settings().regression,
    )
    assert result["verdict"] == "warn"
    latency_item = next(item for item in result["items"] if item["metric"] == "latencyP95")
    assert latency_item["status"] == "warn"
    empty_item = next(item for item in result["items"] if item["metric"] == "emptyRate")
    assert empty_item["status"] == "warn"


@pytest.mark.asyncio
async def test_select_baseline_priority() -> None:
    store = FakeStore(
        [
            _run_row("run-new", metrics=_metrics(0.9, 0.8)),
            _run_row("run-old", metrics=_metrics(0.88, 0.78)),
        ]
    )
    explicit = await regression.select_baseline(
        store=store,
        dataset_id="ds-1",
        run_id="run-current",
        explicit_id="run-explicit",
        settings=_settings(),
    )
    assert explicit == "run-explicit"

    latest = await regression.select_baseline(
        store=store,
        dataset_id="ds-1",
        run_id="run-current",
        explicit_id=None,
        settings=_settings(),
    )
    assert latest in ("run-new", "run-old")

    configured = await regression.select_baseline(
        store=store,
        dataset_id="ds-1",
        run_id="run-current",
        explicit_id=None,
        settings=_settings(baseline_run_id="run-configured"),
    )
    assert configured == "run-configured"


@pytest.mark.asyncio
async def test_create_regression_run_builds_pipeline_request(monkeypatch) -> None:
    captured: dict[str, Any] = {}

    async def fake_create_run(request, **_: Any) -> dict[str, Any]:
        captured["request"] = request
        return {
            "runId": request.runId,
            "datasetId": request.datasetId,
            "status": "pending",
            "total": 2,
            "createdAt": 0,
        }

    monkeypatch.setattr(regression, "create_run", fake_create_run)
    settings = _settings(
        enabled=True,
        dataset_id="ds-1",
        kb_ids=["kb-1"],
        top_k=3,
        concurrency=2,
        max_cases=10,
        baseline_run_id="run-base",
    )
    data = await regression.create_regression_run(
        EvalRegressionRequest(runId="run-1"),
        store=object(),
        client=object(),
        settings=settings,
    )
    request = captured["request"]
    assert data["runId"] == "run-1"
    assert request.datasetId == "ds-1"
    assert request.runConfig.retrievalOnly is True
    assert request.runConfig.kind == "regression"
    assert request.runConfig.retrieval.engine == "pipeline"
    assert request.runConfig.retrieval.rerankTopK == 3
    assert request.runConfig.kbIds == ["kb-1"]
    assert request.runConfig.maxCases == 10
    assert request.runConfig.baselineRunId == "run-base"


@pytest.mark.asyncio
async def test_create_regression_run_requires_dataset() -> None:
    with pytest.raises(ApiError) as exc:
        await regression.create_regression_run(
            EvalRegressionRequest(runId="run-1"),
            store=object(),
            client=object(),
            settings=_settings(dataset_id=""),
        )
    assert exc.value.code == 60007


@pytest.mark.asyncio
async def test_finalize_regression_merges_verdict() -> None:
    store = FakeStore(
        [
            _run_row("run-cur", metrics=None, config={"kind": "regression", "baselineRunId": "run-base"}),
            _run_row("run-base", metrics=_metrics(0.9, 0.8)),
        ]
    )
    merged = await regression.finalize_regression(
        "run-cur",
        metrics=_metrics(0.8, 0.7),
        store=store,
        settings=_settings(),
    )
    assert merged["regression"]["verdict"] == "fail"
    assert merged["regression"]["baselineRunId"] == "run-base"
    assert merged["recall"] == 0.8


@pytest.mark.asyncio
async def test_finalize_regression_without_baseline() -> None:
    store = FakeStore([_run_row("run-cur", metrics=None)])
    merged = await regression.finalize_regression(
        "run-cur",
        metrics=_metrics(0.9, 0.8),
        store=store,
        settings=_settings(),
    )
    assert merged["regression"]["verdict"] == "baseline"


@pytest.mark.asyncio
async def test_pipeline_retrieval_case_uses_reranked_hits(monkeypatch) -> None:
    from agenthub_ai.rag import deps
    from agenthub_ai.rag.retrieve import service as rag_service
    from agenthub_ai.rag.retrieve.service import Hit, RetrievalResult

    async def fake_retrieve(question: str, kb_ids, **_: Any) -> RetrievalResult:
        return RetrievalResult(
            rewritten=question,
            dense=[],
            sparse=[],
            fused=[],
            reranked=[
                Hit(chunk_id="chunk-2", doc_id="doc-1", score=0.9, snippet="a"),
                Hit(chunk_id="chunk-1", doc_id="doc-1", score=0.8, snippet="b"),
            ],
            timings={"rerank": 12, "dense": 3, "sparse": 2},
        )

    monkeypatch.setattr(rag_service, "retrieve", fake_retrieve)
    monkeypatch.setattr(deps, "get_embedder", lambda: object())
    monkeypatch.setattr(deps, "get_qdrant", lambda: object())
    monkeypatch.setattr(deps, "get_bm25", lambda: object())

    case = EvalCase(
        id="case-1",
        case_key="kb_001",
        question="差旅住宿标准是多少",
        kb_ids=["kb-1"],
        ground_truth="",
        relevant_chunk_ids=["chunk-1"],
    )
    result = await runner._process_retrieval_case(
        case,
        kb_ids=["kb-1"],
        top_k=2,
        engine="pipeline",
        settings=get_settings(),
        database=object(),
    )
    assert result["status"] == "success"
    assert result["answer"] == ""
    assert result["citations"] == []
    assert result["first_token_ms"] == 0
    assert result["recall"] == 1.0
    assert result["mrr"] == 0.5
    assert result["rerank_ms"] == 12
    assert [hit["chunkId"] for hit in result["retrieved"]] == ["chunk-2", "chunk-1"]


@pytest.mark.asyncio
async def test_retrieval_only_skips_generation(monkeypatch) -> None:
    from agenthub_ai.eval.retriever import RetrievedChunk

    async def fake_pipeline(question: str, kb_ids, **_: Any):
        return (
            [
                RetrievedChunk(
                    chunk_id="chunk-1",
                    doc_id="doc-1",
                    kb_id="kb-1",
                    content="c",
                    score=1.0,
                    rank=1,
                )
            ],
            7,
        )

    monkeypatch.setattr(runner, "_retrieve_pipeline", fake_pipeline)
    case = EvalCase(
        id="case-1",
        case_key="kb_001",
        question="q",
        kb_ids=[],
        ground_truth="gt",
        relevant_chunk_ids=["chunk-1"],
    )
    result = await runner._process_case(
        case,
        config={"kbIds": ["kb-1"]},
        top_k=1,
        model="fake",
        judge_model="fake",
        max_tokens=64,
        client=object(),
        settings=get_settings(),
        cache=object(),
        database=object(),
        retrieval_only=True,
        engine="pipeline",
    )
    assert result["status"] == "success"
    assert result["answer"] == ""
    assert result["recall"] == 1.0
    assert result["rerank_ms"] == 7


def test_latency_percentiles_in_aggregate() -> None:
    results = [
        {"recall": 1.0, "latencyMs": 100, "retrievedCount": 1, "answer": ""},
        {"recall": 1.0, "latencyMs": 200, "retrievedCount": 1, "answer": ""},
        {"recall": 1.0, "latencyMs": 300, "retrievedCount": 1, "answer": ""},
        {"recall": 1.0, "latencyMs": 400, "retrievedCount": 1, "answer": ""},
    ]
    metrics = aggregate_metrics(results, 0.0)
    assert metrics["latencyP50"] == 200.0
    assert metrics["latencyP95"] == 400.0
    assert metrics["rerankP95"] == 0.0
    assert percentile([], 0.95) is None


@pytest.mark.asyncio
async def test_scheduler_disabled_or_without_dataset() -> None:
    disabled = regression.RegressionScheduler(
        settings=_settings(enabled=False, dataset_id="ds-1"),
        store=object(),
        client=object(),
    )
    disabled.start()
    assert disabled.running is False
    await disabled.stop()

    no_dataset = regression.RegressionScheduler(
        settings=_settings(enabled=True, dataset_id=""),
        store=object(),
        client=object(),
    )
    no_dataset.start()
    assert no_dataset.running is False
    assert await no_dataset.run_once() is None
    await no_dataset.stop()


@pytest.mark.asyncio
async def test_scheduler_ticks_and_stops(monkeypatch) -> None:
    calls: list[EvalRegressionRequest] = []

    async def fake_create(payload: EvalRegressionRequest, **_: Any) -> dict[str, Any]:
        calls.append(payload)
        return {"runId": payload.runId, "status": "pending"}

    monkeypatch.setattr(regression, "create_regression_run", fake_create)
    scheduler = regression.RegressionScheduler(
        settings=_settings(
            enabled=True,
            dataset_id="ds-1",
            initial_delay_s=0,
            interval_s=3600,
            kb_ids=["kb-1"],
            top_k=2,
            baseline_run_id="run-base",
        ),
        store=object(),
        client=object(),
    )

    async def fake_wait(store, run_id: str) -> None:
        return None

    monkeypatch.setattr(scheduler, "_wait", fake_wait)
    scheduler.start()
    assert scheduler.running is True
    await asyncio.sleep(0.05)
    assert len(calls) == 1
    assert calls[0].datasetId == "ds-1"
    assert calls[0].kbIds == ["kb-1"]
    assert calls[0].topK == 2
    assert calls[0].baselineRunId == "run-base"
    await scheduler.stop()
    assert scheduler.running is False
