"""评测存储访问：只读写评测相关表（docs/05 §13.0 边界）。

Java 控制面负责数据集与用例的管理，Python 负责创建运行、写结果与聚合指标。
"""

from __future__ import annotations

import json
import logging
from dataclasses import dataclass, field
from datetime import datetime
from typing import Any, Protocol

from agenthub_ai.infra.db import MySqlDatabase

logger = logging.getLogger(__name__)


@dataclass(slots=True, frozen=True)
class EvalCase:
    id: str
    case_key: str
    question: str
    kb_ids: list[str]
    ground_truth: str
    relevant_chunk_ids: list[str]
    tags: list[str] = field(default_factory=list)
    difficulty: str = "medium"


@dataclass(slots=True, frozen=True)
class EvalRunRow:
    id: str
    dataset_id: str
    name: str
    status: str
    config: dict[str, Any]
    total: int
    succeeded: int
    failed: int
    progress: int
    error_message: str | None = None
    created_by: str = ""
    started_at: datetime | None = None
    finished_at: datetime | None = None
    created_at: datetime | None = None
    metrics: dict[str, Any] | None = None


@dataclass(slots=True, frozen=True)
class EvalResultRow:
    case_id: str
    status: str
    retrieved_count: int = 0
    answer: str = ""
    citations: list[dict[str, Any]] = field(default_factory=list)
    recall: float | None = None
    mrr: float | None = None
    faithfulness: float | None = None
    relevancy: float | None = None
    context_precision: float | None = None
    latency_ms: int = 0
    first_token_ms: int = 0
    tokens_in: int = 0
    tokens_out: int = 0
    judge_failed: bool = False
    error_code: str | None = None


def _load_json(value: Any, default: Any) -> Any:
    if value is None:
        return default
    if isinstance(value, (dict, list)):
        return value
    try:
        return json.loads(value)
    except (TypeError, ValueError):
        return default


def _to_ms(value: datetime | None) -> int | None:
    if value is None:
        return None
    return int(value.timestamp() * 1000)


def _to_case(row: dict[str, Any]) -> EvalCase:
    return EvalCase(
        id=row["id"],
        case_key=row["case_key"],
        question=row["question"],
        kb_ids=[str(item) for item in _load_json(row.get("kb_ids_json"), [])],
        ground_truth=row.get("ground_truth") or "",
        relevant_chunk_ids=[str(item) for item in _load_json(row.get("relevant_chunk_ids_json"), [])],
        tags=[str(item) for item in _load_json(row.get("tags_json"), [])],
        difficulty=row.get("difficulty") or "medium",
    )


def _to_run(row: dict[str, Any]) -> EvalRunRow:
    return EvalRunRow(
        id=row["id"],
        dataset_id=row["dataset_id"],
        name=row.get("name") or "",
        status=row["status"],
        config=_load_json(row.get("config_json"), {}),
        total=int(row.get("total") or 0),
        succeeded=int(row.get("succeeded") or 0),
        failed=int(row.get("failed") or 0),
        progress=int(row.get("progress") or 0),
        error_message=row.get("error_message"),
        created_by=row.get("created_by") or "",
        started_at=row.get("started_at"),
        finished_at=row.get("finished_at"),
        created_at=row.get("created_at"),
        metrics=_load_json(row.get("metrics_json"), None),
    )


def _to_result(row: dict[str, Any]) -> EvalResultRow:
    retrieved = _load_json(row.get("retrieved_json"), [])
    return EvalResultRow(
        case_id=row["case_id"],
        status=row["status"],
        retrieved_count=len(retrieved) if isinstance(retrieved, list) else 0,
        answer=row.get("answer") or "",
        citations=_load_json(row.get("citations_json"), []),
        recall=_float_or_none(row.get("recall")),
        mrr=_float_or_none(row.get("mrr")),
        faithfulness=_float_or_none(row.get("faithfulness")),
        relevancy=_float_or_none(row.get("relevancy")),
        context_precision=_float_or_none(row.get("context_precision")),
        latency_ms=int(row.get("latency_ms") or 0),
        first_token_ms=int(row.get("first_token_ms") or 0),
        tokens_in=int(row.get("tokens_in") or 0),
        tokens_out=int(row.get("tokens_out") or 0),
        judge_failed=bool(row.get("judge_failed")),
        error_code=row.get("error_code"),
    )


def _float_or_none(value: Any) -> float | None:
    if value is None:
        return None
    try:
        return float(value)
    except (TypeError, ValueError):
        return None


class EvalStore(Protocol):
    async def get_dataset(self, dataset_id: str) -> dict[str, Any] | None: ...

    async def list_cases(self, dataset_id: str) -> list[EvalCase]: ...

    async def get_run(self, run_id: str) -> EvalRunRow | None: ...

    async def insert_run(
        self,
        *,
        run_id: str,
        dataset_id: str,
        name: str,
        config: dict[str, Any],
        total: int,
        created_by: str,
    ) -> None: ...

    async def mark_running(self, run_id: str) -> None: ...

    async def update_progress(
        self, run_id: str, *, succeeded: int, failed: int, progress: int
    ) -> None: ...

    async def finish_run(
        self,
        run_id: str,
        *,
        status: str,
        metrics: dict[str, Any] | None,
        error_message: str | None = None,
    ) -> None: ...

    async def cancel_run(self, run_id: str) -> None: ...

    async def list_regression_runs(
        self, dataset_id: str, *, limit: int, exclude_run_id: str = ""
    ) -> list[EvalRunRow]: ...

    async def upsert_result(self, run_id: str, case_id: str, result: dict[str, Any]) -> None: ...

    async def list_results(self, run_id: str) -> list[EvalResultRow]: ...

    async def list_failed_results(self, run_id: str) -> list[EvalResultRow]: ...


class MySqlEvalStore:
    """基于共享 MySQL 的评测存储实现。"""

    def __init__(self, database: MySqlDatabase) -> None:
        self._db = database

    async def get_dataset(self, dataset_id: str) -> dict[str, Any] | None:
        rows = await self._db.query(
            "SELECT id, name, case_count FROM eval_dataset WHERE id = %s AND deleted = 0 LIMIT 1",
            (dataset_id,),
        )
        return rows[0] if rows else None

    async def list_cases(self, dataset_id: str) -> list[EvalCase]:
        rows = await self._db.query(
            "SELECT id, case_key, question, kb_ids_json, ground_truth, "
            "relevant_chunk_ids_json, tags_json, difficulty FROM eval_case "
            "WHERE dataset_id = %s ORDER BY case_key ASC",
            (dataset_id,),
        )
        return [_to_case(row) for row in rows]

    async def get_run(self, run_id: str) -> EvalRunRow | None:
        rows = await self._db.query(
            "SELECT id, dataset_id, name, status, config_json, metrics_json, total, "
            "succeeded, failed, progress, error_message, created_by, started_at, "
            "finished_at, created_at FROM eval_run WHERE id = %s LIMIT 1",
            (run_id,),
        )
        return _to_run(rows[0]) if rows else None

    async def insert_run(
        self,
        *,
        run_id: str,
        dataset_id: str,
        name: str,
        config: dict[str, Any],
        total: int,
        created_by: str,
    ) -> None:
        await self._db.execute(
            "INSERT INTO eval_run (id, dataset_id, name, status, config_json, total, "
            "succeeded, failed, progress, created_by, created_at) "
            "VALUES (%s, %s, %s, 'pending', %s, %s, 0, 0, 0, %s, CURRENT_TIMESTAMP(3))",
            (run_id, dataset_id, name, json.dumps(config, ensure_ascii=False), total, created_by),
        )

    async def mark_running(self, run_id: str) -> None:
        await self._db.execute(
            "UPDATE eval_run SET status = 'running', started_at = CURRENT_TIMESTAMP(3) "
            "WHERE id = %s AND status = 'pending'",
            (run_id,),
        )

    async def update_progress(
        self, run_id: str, *, succeeded: int, failed: int, progress: int
    ) -> None:
        await self._db.execute(
            "UPDATE eval_run SET succeeded = %s, failed = %s, progress = %s WHERE id = %s",
            (succeeded, failed, max(0, min(100, progress)), run_id),
        )

    async def finish_run(
        self,
        run_id: str,
        *,
        status: str,
        metrics: dict[str, Any] | None,
        error_message: str | None = None,
    ) -> None:
        await self._db.execute(
            "UPDATE eval_run SET status = %s, metrics_json = %s, error_message = %s, "
            "finished_at = CURRENT_TIMESTAMP(3) WHERE id = %s",
            (status, json.dumps(metrics, ensure_ascii=False) if metrics is not None else None, error_message, run_id),
        )

    async def cancel_run(self, run_id: str) -> None:
        await self._db.execute(
            "UPDATE eval_run SET status = 'cancelled', finished_at = CURRENT_TIMESTAMP(3) "
            "WHERE id = %s AND status IN ('pending', 'running')",
            (run_id,),
        )

    async def list_regression_runs(
        self, dataset_id: str, *, limit: int, exclude_run_id: str = ""
    ) -> list[EvalRunRow]:
        """按创建时间倒序返回同数据集的回归运行，供基线选择与趋势查询。"""

        rows = await self._db.query(
            "SELECT id, dataset_id, name, status, config_json, metrics_json, total, "
            "succeeded, failed, progress, error_message, created_by, started_at, "
            "finished_at, created_at FROM eval_run "
            "WHERE dataset_id = %s AND id <> %s "
            "AND JSON_UNQUOTE(JSON_EXTRACT(config_json, '$.kind')) = 'regression' "
            "ORDER BY created_at DESC LIMIT %s",
            (dataset_id, exclude_run_id, max(1, int(limit))),
        )
        return [_to_run(row) for row in rows]

    async def upsert_result(self, run_id: str, case_id: str, result: dict[str, Any]) -> None:
        await self._db.execute(
            "INSERT INTO eval_result (id, run_id, case_id, status, retrieved_json, answer, "
            "citations_json, recall, mrr, faithfulness, relevancy, context_precision, "
            "latency_ms, first_token_ms, tokens_in, tokens_out, judge_failed, error_code, created_at) "
            "VALUES (%s, %s, %s, %s, %s, %s, %s, %s, %s, %s, %s, %s, %s, %s, %s, %s, %s, %s, "
            "CURRENT_TIMESTAMP(3)) "
            "ON DUPLICATE KEY UPDATE status = VALUES(status), retrieved_json = VALUES(retrieved_json), "
            "answer = VALUES(answer), citations_json = VALUES(citations_json), recall = VALUES(recall), "
            "mrr = VALUES(mrr), faithfulness = VALUES(faithfulness), relevancy = VALUES(relevancy), "
            "context_precision = VALUES(context_precision), latency_ms = VALUES(latency_ms), "
            "first_token_ms = VALUES(first_token_ms), tokens_in = VALUES(tokens_in), "
            "tokens_out = VALUES(tokens_out), judge_failed = VALUES(judge_failed), "
            "error_code = VALUES(error_code)",
            (
                result["id"],
                run_id,
                case_id,
                result["status"],
                json.dumps(result.get("retrieved"), ensure_ascii=False),
                result.get("answer") or "",
                json.dumps(result.get("citations") or [], ensure_ascii=False),
                result.get("recall"),
                result.get("mrr"),
                result.get("faithfulness"),
                result.get("relevancy"),
                result.get("context_precision"),
                int(result.get("latency_ms") or 0),
                int(result.get("first_token_ms") or 0),
                int(result.get("tokens_in") or 0),
                int(result.get("tokens_out") or 0),
                1 if result.get("judge_failed") else 0,
                result.get("error_code"),
            ),
        )

    async def list_results(self, run_id: str) -> list[EvalResultRow]:
        rows = await self._db.query(
            "SELECT case_id, status, retrieved_json, answer, citations_json, recall, mrr, "
            "faithfulness, relevancy, context_precision, latency_ms, first_token_ms, "
            "tokens_in, tokens_out, judge_failed, error_code FROM eval_result "
            "WHERE run_id = %s ORDER BY created_at ASC",
            (run_id,),
        )
        return [_to_result(row) for row in rows]

    async def list_failed_results(self, run_id: str) -> list[EvalResultRow]:
        rows = await self._db.query(
            "SELECT case_id, status, retrieved_json, answer, citations_json, recall, mrr, "
            "faithfulness, relevancy, context_precision, latency_ms, first_token_ms, "
            "tokens_in, tokens_out, judge_failed, error_code FROM eval_result "
            "WHERE run_id = %s AND status IN ('failed', 'judge_failed') "
            "ORDER BY created_at ASC",
            (run_id,),
        )
        return [_to_result(row) for row in rows]


def run_timestamps(run: EvalRunRow) -> tuple[int | None, int | None, int | None]:
    """返回 (startedAt, finishedAt, createdAt) 的毫秒时间戳。"""

    return _to_ms(run.started_at), _to_ms(run.finished_at), _to_ms(run.created_at)
