"""评测运行器测试：执行、聚合、取消、重跑失败与配置校验。"""

from __future__ import annotations

from dataclasses import replace
from datetime import datetime
from typing import Any

import pytest

from agenthub_ai.api.schemas import EvalRunCreateRequest
from agenthub_ai.eval.store import EvalCase, EvalResultRow, EvalRunRow
from agenthub_ai.infra.errors import ApiError
from agenthub_ai.llm.deepseek import Completion, StreamChunk
from agenthub_ai.settings import get_settings


class FakeStore:
    def __init__(
        self,
        dataset: dict[str, Any] | None,
        cases: list[EvalCase],
    ) -> None:
        self.dataset = dataset
        self.cases = cases
        self.runs: dict[str, EvalRunRow] = {}
        self.results: dict[str, list[dict[str, Any]]] = {}

    async def get_dataset(self, dataset_id: str) -> dict[str, Any] | None:
        return self.dataset if self.dataset and self.dataset["id"] == dataset_id else None

    async def list_cases(self, dataset_id: str) -> list[EvalCase]:
        return list(self.cases)

    async def get_run(self, run_id: str) -> EvalRunRow | None:
        return self.runs.get(run_id)

    async def insert_run(self, *, run_id, dataset_id, name, config, total, created_by) -> None:
        self.runs[run_id] = EvalRunRow(
            id=run_id,
            dataset_id=dataset_id,
            name=name,
            status="pending",
            config=config,
            total=total,
            succeeded=0,
            failed=0,
            progress=0,
            created_by=created_by,
            created_at=datetime.now(),
        )

    async def mark_running(self, run_id: str) -> None:
        run = self.runs[run_id]
        self.runs[run_id] = replace(run, status="running", started_at=datetime.now())

    async def update_progress(self, run_id, *, succeeded, failed, progress) -> None:
        run = self.runs[run_id]
        self.runs[run_id] = replace(run, succeeded=succeeded, failed=failed, progress=progress)

    async def finish_run(self, run_id, *, status, metrics, error_message=None) -> None:
        run = self.runs[run_id]
        self.runs[run_id] = replace(
            run,
            status=status,
            metrics=metrics,
            error_message=error_message,
            finished_at=datetime.now(),
        )

    async def cancel_run(self, run_id: str) -> None:
        run = self.runs[run_id]
        if run.status in ("pending", "running"):
            self.runs[run_id] = replace(run, status="cancelled", finished_at=datetime.now())

    async def upsert_result(self, run_id, case_id, result) -> None:
        rows = [row for row in self.results.get(run_id, []) if row["case_id"] != case_id]
        rows.append({"case_id": case_id, **result})
        self.results[run_id] = rows

    def _to_row(self, item: dict[str, Any]) -> EvalResultRow:
        return EvalResultRow(
            case_id=item["case_id"],
            status=item["status"],
            retrieved_count=len(item.get("retrieved") or []),
            answer=item.get("answer") or "",
            citations=item.get("citations") or [],
            recall=item.get("recall"),
            mrr=item.get("mrr"),
            faithfulness=item.get("faithfulness"),
            relevancy=item.get("relevancy"),
            context_precision=item.get("context_precision"),
            latency_ms=int(item.get("latency_ms") or 0),
            first_token_ms=int(item.get("first_token_ms") or 0),
            tokens_in=int(item.get("tokens_in") or 0),
            tokens_out=int(item.get("tokens_out") or 0),
            judge_failed=bool(item.get("judge_failed")),
            error_code=item.get("error_code"),
        )

    async def list_results(self, run_id: str) -> list[EvalResultRow]:
        return [self._to_row(row) for row in self.results.get(run_id, [])]

    async def list_failed_results(self, run_id: str) -> list[EvalResultRow]:
        return [row for row in await self.list_results(run_id) if row.status in ("failed", "judge_failed")]


class FakeDatabase:
    def __init__(self, rows: list[dict[str, Any]]) -> None:
        self.rows = rows

    async def query(self, sql: str, params=()) -> list[dict[str, Any]]:
        return list(self.rows)


class FakeLLM:
    def __init__(self, answer: str = "差旅住宿标准为每晚 600 元[1]") -> None:
        self.answer = answer

    async def stream_chat(self, messages, **_: object):
        half = max(1, len(self.answer) // 2)
        yield StreamChunk(delta=self.answer[:half])
        yield StreamChunk(
            delta=self.answer[half:],
            finish_reason="stop",
            input_tokens=12,
            output_tokens=8,
        )

    async def complete_chat(self, messages, **_: object) -> Completion:
        text = " ".join(message.get("content", "") for message in messages)
        if "原子陈述" in text:
            return Completion(text='{"claims":[{"text":"a","label":"supported"}],"supported":1,"total":1}')
        if "1 到 5 分" in text:
            return Completion(text='{"score":4,"reason":"ok"}')
        return Completion(text='{"labels":[true]}')


def _case() -> EvalCase:
    return EvalCase(
        id="case-1",
        case_key="kb_001",
        question="差旅住宿标准是多少",
        kb_ids=["kb-1"],
        ground_truth="每晚 600 元",
        relevant_chunk_ids=["chunk-1"],
    )


def _run(config: dict[str, Any] | None = None) -> EvalRunRow:
    return EvalRunRow(
        id="run-1",
        dataset_id="ds-1",
        name="测试运行",
        status="pending",
        config=config
        or {
            "concurrency": 2,
            "retrieval": {"rerankTopK": 5},
            "model": "fake",
            "judgeModel": "fake",
            "maxTokens": 512,
            "kbIds": [],
        },
        total=1,
        succeeded=0,
        failed=0,
        progress=0,
        created_by="user-1",
        created_at=datetime.now(),
    )


@pytest.mark.asyncio
async def test_execute_run_completes_and_aggregates(monkeypatch) -> None:
    from agenthub_ai.eval import runner

    store = FakeStore({"id": "ds-1", "name": "数据集", "case_count": 1}, [_case()])
    store.runs["run-1"] = _run()
    db = FakeDatabase(
        [
            {
                "chunk_id": "chunk-1",
                "doc_id": "doc-1",
                "kb_id": "kb-1",
                "content": "员工差旅住宿标准为每晚 600 元。",
            }
        ]
    )
    monkeypatch.setattr(runner, "get_database", lambda: db)

    await runner.execute_run(
        "run-1", store=store, client=FakeLLM(), settings=get_settings()
    )

    run = store.runs["run-1"]
    assert run.status == "completed"
    assert run.succeeded == 1
    assert run.progress == 100
    assert run.metrics is not None
    assert run.metrics["recall"] == 1.0
    assert run.metrics["mrr"] == 1.0
    assert run.metrics["faithfulness"] == 1.0
    assert run.metrics["relevancy"] == 0.75
    assert run.metrics["contextPrecision"] == 1.0
    row = store.results["run-1"][0]
    assert row["status"] == "success"
    assert row["citations"] == [{"index": 1, "chunkId": "chunk-1"}]


@pytest.mark.asyncio
async def test_execute_run_resumes_and_skips_success(monkeypatch) -> None:
    from agenthub_ai.eval import runner

    store = FakeStore({"id": "ds-1", "name": "数据集", "case_count": 1}, [_case()])
    store.runs["run-1"] = _run()
    store.results["run-1"] = [
        {
            "case_id": "case-1",
            "status": "success",
            "retrieved": [{"chunkId": "chunk-1"}],
            "answer": "已存在",
            "citations": [],
            "recall": 1.0,
            "mrr": 1.0,
        }
    ]
    monkeypatch.setattr(runner, "get_database", lambda: FakeDatabase([]))

    await runner.execute_run(
        "run-1", store=store, client=FakeLLM(), settings=get_settings()
    )
    assert store.runs["run-1"].status == "completed"
    assert len(store.results["run-1"]) == 1
    assert store.results["run-1"][0]["answer"] == "已存在"


@pytest.mark.asyncio
async def test_cancel_pending_run_and_terminal_guard() -> None:
    from agenthub_ai.eval import runner

    store = FakeStore(None, [])
    store.runs["run-1"] = _run()
    result = await runner.cancel_run("run-1", store=store)
    assert result == {"status": "cancelled"}
    assert store.runs["run-1"].status == "cancelled"

    with pytest.raises(ApiError) as exc:
        await runner.cancel_run("run-1", store=store)
    assert exc.value.code == 60004


@pytest.mark.asyncio
async def test_retry_failed_copies_only_failed_cases(monkeypatch) -> None:
    from agenthub_ai.eval import runner

    store = FakeStore({"id": "ds-1", "name": "数据集", "case_count": 1}, [_case()])
    store.runs["run-1"] = replace(_run(), status="completed")
    store.results["run-1"] = [
        {
            "case_id": "case-1",
            "status": "failed",
            "retrieved": [],
            "answer": "",
            "citations": [],
        }
    ]
    monkeypatch.setattr(runner, "_schedule", lambda *args, **kwargs: None)

    from agenthub_ai.api.schemas import EvalRetryFailedRequest

    data = await runner.retry_failed(
        "run-1",
        EvalRetryFailedRequest(traceId="t", newRunId="run-2"),
        store=store,
        client=FakeLLM(),
        settings=get_settings(),
    )
    assert data == {"newRunId": "run-2", "total": 1, "status": "pending"}
    assert store.runs["run-2"].config["retryCaseIds"] == ["case-1"]


@pytest.mark.asyncio
async def test_execute_run_with_empty_retry_list_processes_nothing(monkeypatch) -> None:
    from agenthub_ai.eval import runner

    config = {
        "concurrency": 2,
        "retrieval": {"rerankTopK": 5},
        "model": "fake",
        "judgeModel": "fake",
        "maxTokens": 512,
        "kbIds": [],
        "retryCaseIds": [],
    }
    store = FakeStore({"id": "ds-1", "name": "数据集", "case_count": 1}, [_case()])
    store.runs["run-1"] = _run(config)
    monkeypatch.setattr(runner, "get_database", lambda: FakeDatabase([]))

    await runner.execute_run(
        "run-1", store=store, client=FakeLLM(), settings=get_settings()
    )
    assert store.runs["run-1"].status == "completed"
    assert store.results.get("run-1") is None


@pytest.mark.asyncio
async def test_create_run_validation(monkeypatch) -> None:
    from agenthub_ai.eval import runner

    store = FakeStore({"id": "ds-1", "name": "数据集", "case_count": 1}, [_case()])
    monkeypatch.setattr(runner, "_schedule", lambda *args, **kwargs: None)
    settings = get_settings()

    base = {
        "userId": "user-1",
        "runId": "run-x",
        "datasetId": "ds-1",
        "name": "n",
        "config": {"concurrency": 11},
    }
    with pytest.raises(ApiError) as exc:
        await runner.create_run(
            EvalRunCreateRequest.model_validate(base),
            store=store,
            client=FakeLLM(),
            settings=settings,
        )
    assert exc.value.code == 60010

    too_many_tokens = {**base, "config": {"maxTokens": 10}}
    with pytest.raises(ApiError) as exc:
        await runner.create_run(
            EvalRunCreateRequest.model_validate(too_many_tokens),
            store=store,
            client=FakeLLM(),
            settings=settings,
        )
    assert exc.value.code == 60007

    missing_dataset = {**base, "datasetId": "ds-missing"}
    with pytest.raises(ApiError) as exc:
        await runner.create_run(
            EvalRunCreateRequest.model_validate(missing_dataset),
            store=store,
            client=FakeLLM(),
            settings=settings,
        )
    assert exc.value.code == 60002

    created = await runner.create_run(
        EvalRunCreateRequest.model_validate(base | {"config": {"concurrency": 3}}),
        store=store,
        client=FakeLLM(),
        settings=settings,
    )
    assert created["runId"] == "run-x"
    assert created["total"] == 1

    again = await runner.create_run(
        EvalRunCreateRequest.model_validate(base | {"config": {"concurrency": 3}}),
        store=store,
        client=FakeLLM(),
        settings=settings,
    )
    assert again == created
