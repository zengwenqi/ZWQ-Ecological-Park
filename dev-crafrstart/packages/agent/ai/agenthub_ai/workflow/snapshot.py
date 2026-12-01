"""工作流重跑快照（docs/04 §11.6、docs/05 §13.8）。

快照键为 `agenthub:workflow:snapshot:{runId}`，TTL 24 小时；Redis 不可用时
退化为进程内快照，保证单实例本地联调仍可重跑。
"""

from __future__ import annotations

import json
import logging
import time
from dataclasses import dataclass, field
from typing import Any

from agenthub_ai.settings import get_settings

logger = logging.getLogger(__name__)

KEY_PREFIX = "agenthub:workflow:snapshot:"


def snapshot_key(run_id: str) -> str:
    return f"{KEY_PREFIX}{run_id}"


@dataclass(slots=True)
class RunSnapshot:
    run_id: str
    workflow_id: str
    workflow_version: int
    outputs: dict[str, Any] = field(default_factory=dict)
    statuses: dict[str, str] = field(default_factory=dict)
    failed_node_ids: list[str] = field(default_factory=list)
    attempt: int = 1
    saved_at: int = 0

    def to_json(self) -> str:
        return json.dumps(
            {
                "runId": self.run_id,
                "workflowId": self.workflow_id,
                "workflowVersion": self.workflow_version,
                "outputs": self.outputs,
                "statuses": self.statuses,
                "failedNodeIds": self.failed_node_ids,
                "attempt": self.attempt,
                "savedAt": self.saved_at,
            },
            ensure_ascii=False,
            separators=(",", ":"),
            default=str,
        )

    @classmethod
    def from_json(cls, raw: str) -> RunSnapshot | None:
        try:
            data = json.loads(raw)
        except (TypeError, ValueError):
            return None
        if not isinstance(data, dict) or not data.get("runId"):
            return None
        return cls(
            run_id=str(data["runId"]),
            workflow_id=str(data.get("workflowId") or ""),
            workflow_version=int(data.get("workflowVersion") or 0),
            outputs=dict(data.get("outputs") or {}),
            statuses=dict(data.get("statuses") or {}),
            failed_node_ids=list(data.get("failedNodeIds") or []),
            attempt=int(data.get("attempt") or 1),
            saved_at=int(data.get("savedAt") or 0),
        )


class SnapshotStore:
    """Redis 优先、进程内兜底的快照存储。"""

    def __init__(self, *, ttl_s: int = 86400, client: Any = None) -> None:
        self._ttl_s = ttl_s
        self._client = client
        self._memory: dict[str, tuple[float, str]] = {}

    async def save(self, snapshot: RunSnapshot) -> None:
        snapshot.saved_at = int(time.time() * 1000)
        raw = snapshot.to_json()
        if self._client is not None:
            try:
                await self._client.set(snapshot_key(snapshot.run_id), raw, ex=self._ttl_s)
                return
            except Exception as exc:  # noqa: BLE001 - 快照失败不能中断主链路
                logger.warning(
                    "workflow_snapshot_redis_failed: %s",
                    exc,
                    extra={"event": "workflow_snapshot_redis_failed"},
                )
        self._memory[snapshot.run_id] = (time.time() + self._ttl_s, raw)

    async def load(self, run_id: str) -> RunSnapshot | None:
        if self._client is not None:
            try:
                raw = await self._client.get(snapshot_key(run_id))
                if raw:
                    return RunSnapshot.from_json(raw)
            except Exception as exc:  # noqa: BLE001
                logger.warning(
                    "workflow_snapshot_read_failed: %s",
                    exc,
                    extra={"event": "workflow_snapshot_read_failed"},
                )
        entry = self._memory.get(run_id)
        if entry is None:
            return None
        expires_at, raw = entry
        if expires_at <= time.time():
            self._memory.pop(run_id, None)
            return None
        return RunSnapshot.from_json(raw)

    async def close(self) -> None:
        if self._client is None:
            return
        try:
            await self._client.aclose()
        except Exception as exc:  # noqa: BLE001
            logger.warning(
                "workflow_snapshot_close_failed: %s",
                exc,
                extra={"event": "workflow_snapshot_close_failed"},
            )


_store: SnapshotStore | None = None


def get_snapshot_store() -> SnapshotStore:
    global _store
    if _store is not None:
        return _store
    settings = get_settings()
    client = None
    if settings.redis.enabled:
        import redis.asyncio as redis_async

        client = redis_async.Redis(
            host=settings.redis.host,
            port=settings.redis.port,
            db=settings.redis.db,
            password=settings.redis.password or None,
            socket_connect_timeout=settings.redis.timeout_s,
            socket_timeout=settings.redis.timeout_s,
            decode_responses=True,
        )
    _store = SnapshotStore(ttl_s=settings.workflow.snapshot_ttl_s, client=client)
    return _store


def reset_snapshot_store() -> None:
    global _store
    _store = None


async def close_snapshot_store() -> None:
    global _store
    if _store is not None:
        await _store.close()
    _store = None
