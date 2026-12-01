"""工作流数据访问：只读 workflow，读写 workflow_run / workflow_node_run（docs/05 §13.8）。

Python 侧受 docs/05 §13.0 读写边界约束：运行相关表由 Python 独占写入，
工作流定义与 Prompt 版本仅读取。
"""

from __future__ import annotations

import json
import logging
from dataclasses import dataclass
from datetime import datetime, timezone
from typing import Any

from agenthub_ai.infra.db import DatabaseUnavailable, MySqlDatabase, get_database

logger = logging.getLogger(__name__)

STATUS_PENDING = "pending"
STATUS_RUNNING = "running"
STATUS_SUCCESS = "success"
STATUS_FAILED = "failed"
STATUS_CANCELLED = "cancelled"
STATUS_SKIPPED = "skipped"

TERMINAL_STATUSES = (STATUS_SUCCESS, STATUS_FAILED, STATUS_CANCELLED, STATUS_SKIPPED)


def utc_now() -> datetime:
    """MySQL DATETIME(3) 使用无时区 UTC，与 Java 写入保持一致。"""

    return datetime.now(timezone.utc).replace(tzinfo=None)


def to_millis(value: datetime | None) -> int | None:
    if value is None:
        return None
    if value.tzinfo is None:
        value = value.replace(tzinfo=timezone.utc)
    return int(value.timestamp() * 1000)


def load_json(raw: Any) -> Any:
    if raw is None or raw == "":
        return None
    if isinstance(raw, (dict, list)):
        return raw
    try:
        return json.loads(raw)
    except (TypeError, ValueError):
        return None


def dump_json(value: Any) -> str:
    return json.dumps(value, ensure_ascii=False, separators=(",", ":"), default=str)


@dataclass(slots=True, frozen=True)
class WorkflowRecord:
    id: str
    version: int
    dag_json: Any
    owner_id: str
    name: str


@dataclass(slots=True, frozen=True)
class NodeRunRecord:
    id: str
    node_key: str
    attempt: int
    status: str
    output_digest: str
    finished_at: datetime | None


class WorkflowStore:
    """工作流运行仓储；每次操作使用短连接，与评测/记忆实现一致。"""

    def __init__(self, database: MySqlDatabase) -> None:
        self._db = database

    async def load_workflow(self, workflow_id: str) -> WorkflowRecord | None:
        rows = await self._db.query(
            "SELECT id, version, dag_json, owner_id, name FROM workflow "
            "WHERE id = %s AND deleted = 0",
            (workflow_id,),
        )
        if not rows:
            return None
        row = rows[0]
        return WorkflowRecord(
            id=str(row["id"]),
            version=int(row.get("version") or 0),
            dag_json=row.get("dag_json"),
            owner_id=str(row.get("owner_id") or ""),
            name=str(row.get("name") or ""),
        )

    async def get_run(self, run_id: str) -> dict[str, Any] | None:
        rows = await self._db.query(
            "SELECT id, workflow_id, workflow_version, user_id, trace_id, status, inputs_json, "
            "outputs_json, error_code, error_message, duration_ms, started_at, finished_at "
            "FROM workflow_run WHERE id = %s",
            (run_id,),
        )
        if not rows:
            return None
        row = rows[0]
        return {
            "runId": str(row["id"]),
            "workflowId": str(row["workflow_id"]),
            "workflowVersion": int(row.get("workflow_version") or 0),
            "userId": str(row.get("user_id") or ""),
            "traceId": str(row.get("trace_id") or ""),
            "status": str(row.get("status") or ""),
            "inputs": load_json(row.get("inputs_json")) or {},
            "outputs": load_json(row.get("outputs_json")),
            "errorCode": row.get("error_code"),
            "errorMessage": row.get("error_message"),
            "durationMs": int(row.get("duration_ms") or 0),
            "startedAt": to_millis(row.get("started_at")),
            "finishedAt": to_millis(row.get("finished_at")),
        }

    async def create_run(
        self,
        *,
        run_id: str,
        workflow_id: str,
        workflow_version: int,
        user_id: str,
        trace_id: str,
        inputs: dict[str, Any],
    ) -> None:
        await self._db.execute(
            "INSERT INTO workflow_run (id, workflow_id, workflow_version, user_id, trace_id, "
            "status, inputs_json, duration_ms, created_at) "
            "VALUES (%s, %s, %s, %s, %s, %s, %s, 0, %s)",
            (
                run_id,
                workflow_id,
                workflow_version,
                user_id,
                trace_id[:32],
                STATUS_PENDING,
                dump_json(inputs),
                utc_now(),
            ),
        )

    async def mark_running(self, run_id: str, started_at: datetime | None = None) -> None:
        await self._db.execute(
            "UPDATE workflow_run SET status = %s, started_at = %s, finished_at = NULL, "
            "duration_ms = 0, error_code = NULL, error_message = NULL WHERE id = %s",
            (STATUS_RUNNING, started_at or utc_now(), run_id),
        )

    async def finish_run(
        self,
        run_id: str,
        *,
        status: str,
        duration_ms: int,
        outputs: dict[str, Any] | None = None,
        error_code: str | None = None,
        error_message: str | None = None,
    ) -> None:
        await self._db.execute(
            "UPDATE workflow_run SET status = %s, outputs_json = %s, error_code = %s, "
            "error_message = %s, duration_ms = %s, finished_at = %s WHERE id = %s",
            (
                status,
                dump_json(outputs) if outputs is not None else None,
                error_code,
                (error_message or "")[:500] or None,
                int(duration_ms),
                utc_now(),
                run_id,
            ),
        )

    async def insert_node_run(
        self,
        *,
        node_run_id: str,
        run_id: str,
        node_key: str,
        attempt: int,
        status: str,
        input_digest: str = "",
        input_json: str = "",
        started_at: datetime | None = None,
    ) -> None:
        await self._db.execute(
            "INSERT INTO workflow_node_run (id, run_id, node_key, attempt, status, "
            "input_digest, output_digest, input_json, output_json, tokens_in, tokens_out, "
            "duration_ms, error_code, error_message, started_at, finished_at) "
            "VALUES (%s, %s, %s, %s, %s, %s, '', %s, '', 0, 0, 0, NULL, NULL, %s, %s)",
            (
                node_run_id,
                run_id,
                node_key,
                attempt,
                status,
                input_digest,
                input_json,
                started_at,
                None if status == STATUS_RUNNING else utc_now(),
            ),
        )

    async def update_node_run(
        self,
        node_run_id: str,
        *,
        status: str,
        output_digest: str = "",
        output_json: str = "",
        tokens_in: int = 0,
        tokens_out: int = 0,
        duration_ms: int = 0,
        error_code: str | None = None,
        error_message: str | None = None,
        finished_at: datetime | None = None,
    ) -> None:
        await self._db.execute(
            "UPDATE workflow_node_run SET status = %s, output_digest = %s, output_json = %s, "
            "tokens_in = %s, tokens_out = %s, duration_ms = %s, error_code = %s, "
            "error_message = %s, finished_at = %s WHERE id = %s",
            (
                status,
                output_digest,
                output_json,
                int(tokens_in),
                int(tokens_out),
                int(duration_ms),
                error_code,
                (error_message or "")[:500] or None,
                finished_at or utc_now(),
                node_run_id,
            ),
        )

    async def list_node_runs(self, run_id: str) -> list[NodeRunRecord]:
        rows = await self._db.query(
            "SELECT id, node_key, attempt, status, output_digest, finished_at "
            "FROM workflow_node_run WHERE run_id = %s ORDER BY attempt, node_key",
            (run_id,),
        )
        return [
            NodeRunRecord(
                id=str(row["id"]),
                node_key=str(row["node_key"]),
                attempt=int(row.get("attempt") or 0),
                status=str(row.get("status") or ""),
                output_digest=str(row.get("output_digest") or ""),
                finished_at=row.get("finished_at"),
            )
            for row in rows
        ]

    async def resolve_prompt(self, prompt_ref: str | None) -> str | None:
        """按版本 ID 或模板键取启用模板，找不到返回 None（docs/04 §11.2）。"""

        reference = (prompt_ref or "").strip()
        if not reference:
            return None
        try:
            rows = await self._db.query(
                "SELECT content FROM prompt_version WHERE id = %s AND status = 'active' LIMIT 1",
                (reference,),
            )
            if not rows:
                rows = await self._db.query(
                    "SELECT content FROM prompt_version WHERE prompt_key = %s AND status = 'active' "
                    "ORDER BY version DESC LIMIT 1",
                    (reference,),
                )
        except DatabaseUnavailable as exc:
            logger.warning(
                "workflow_prompt_unavailable: %s",
                exc,
                extra={"event": "workflow_prompt_unavailable"},
            )
            return None
        return str(rows[0]["content"]) if rows else None


def get_workflow_store() -> WorkflowStore:
    return WorkflowStore(get_database())
