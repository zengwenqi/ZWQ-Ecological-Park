"""记忆与消息的存储访问。

MySQL 为事实源；Qdrant 未启用时向量字段留空，去重降级为
「同 key 或同 value」的确定性规则（docs/04 §8.4 的本地降级）。
"""

from __future__ import annotations

import logging
from dataclasses import dataclass
from datetime import datetime
from typing import Any, Protocol, Sequence

from agenthub_ai.infra.db import MySqlDatabase

logger = logging.getLogger(__name__)

_SELECT_COLUMNS = (
    "id, user_id, type, mem_key, value, confidence, status, last_hit_at, created_at, updated_at"
)


@dataclass(slots=True, frozen=True)
class MemoryRecord:
    id: str
    user_id: str
    type: str
    key: str
    value: str
    confidence: float
    status: str
    last_hit_at: datetime | None = None
    created_at: datetime | None = None
    updated_at: datetime | None = None


@dataclass(slots=True, frozen=True)
class MessageRow:
    id: str
    role: str
    content: str
    created_at: datetime | None = None


class MemoryStore(Protocol):
    async def is_memory_enabled(self, user_id: str) -> bool: ...

    async def active_count(self, user_id: str) -> int: ...

    async def find_active_by_key(self, user_id: str, key: str) -> MemoryRecord | None: ...

    async def find_active_by_value(self, user_id: str, value: str) -> MemoryRecord | None: ...

    async def insert(self, record: MemoryRecord) -> None: ...

    async def update_value(
        self,
        memory_id: str,
        *,
        value: str,
        confidence: float,
        conversation_id: str | None,
        message_id: str | None,
    ) -> None: ...

    async def touch(self, memory_id: str) -> None: ...

    async def archive_oldest(self, user_id: str) -> None: ...

    async def delete_item(self, user_id: str, memory_id: str) -> int: ...

    async def clear(self, user_id: str, mem_type: str | None = None) -> int: ...

    async def fetch_messages(
        self, conversation_id: str, message_ids: Sequence[str]
    ) -> list[MessageRow]: ...

    async def fetch_range(
        self,
        conversation_id: str,
        from_message_id: str | None,
        to_message_id: str | None,
        limit: int = 40,
    ) -> list[MessageRow]: ...


def _to_record(row: dict[str, Any]) -> MemoryRecord:
    return MemoryRecord(
        id=row["id"],
        user_id=row["user_id"],
        type=row["type"],
        key=row["mem_key"],
        value=row["value"],
        confidence=float(row["confidence"] or 0),
        status=row["status"],
        last_hit_at=row.get("last_hit_at"),
        created_at=row.get("created_at"),
        updated_at=row.get("updated_at"),
    )


def _to_message(row: dict[str, Any]) -> MessageRow:
    return MessageRow(
        id=row["id"],
        role=row["role"],
        content=row.get("content") or "",
        created_at=row.get("created_at"),
    )


class MySqlMemoryStore:
    """基于共享 MySQL 的存储实现。"""

    def __init__(self, database: MySqlDatabase) -> None:
        self._db = database

    async def is_memory_enabled(self, user_id: str) -> bool:
        rows = await self._db.query(
            "SELECT memory_enabled FROM `user` WHERE id = %s AND deleted = 0 LIMIT 1",
            (user_id,),
        )
        return bool(rows and rows[0].get("memory_enabled"))

    async def active_count(self, user_id: str) -> int:
        rows = await self._db.query(
            "SELECT COUNT(*) AS total FROM memory_item WHERE user_id = %s AND status = 'active'",
            (user_id,),
        )
        return int(rows[0]["total"]) if rows else 0

    async def find_active_by_key(self, user_id: str, key: str) -> MemoryRecord | None:
        rows = await self._db.query(
            f"SELECT {_SELECT_COLUMNS} FROM memory_item "
            "WHERE user_id = %s AND mem_key = %s AND status = 'active' "
            "ORDER BY confidence DESC, updated_at DESC LIMIT 1",
            (user_id, key),
        )
        return _to_record(rows[0]) if rows else None

    async def find_active_by_value(self, user_id: str, value: str) -> MemoryRecord | None:
        rows = await self._db.query(
            f"SELECT {_SELECT_COLUMNS} FROM memory_item "
            "WHERE user_id = %s AND value = %s AND status = 'active' "
            "ORDER BY confidence DESC, updated_at DESC LIMIT 1",
            (user_id, value),
        )
        return _to_record(rows[0]) if rows else None

    async def insert(self, record: MemoryRecord) -> None:
        await self._db.execute(
            "INSERT INTO memory_item (id, user_id, type, mem_key, value, confidence, "
            "source_conversation_id, source_message_id, embedding_id, status, "
            "last_hit_at, expires_at, created_at, updated_at) "
            "VALUES (%s, %s, %s, %s, %s, %s, NULL, NULL, NULL, 'active', NULL, NULL, "
            "CURRENT_TIMESTAMP(3), CURRENT_TIMESTAMP(3))",
            (
                record.id,
                record.user_id,
                record.type,
                record.key,
                record.value,
                record.confidence,
            ),
        )

    async def update_value(
        self,
        memory_id: str,
        *,
        value: str,
        confidence: float,
        conversation_id: str | None,
        message_id: str | None,
    ) -> None:
        await self._db.execute(
            "UPDATE memory_item SET value = %s, confidence = %s, "
            "source_conversation_id = COALESCE(%s, source_conversation_id), "
            "source_message_id = COALESCE(%s, source_message_id), "
            "updated_at = CURRENT_TIMESTAMP(3) WHERE id = %s",
            (value, confidence, conversation_id, message_id, memory_id),
        )

    async def touch(self, memory_id: str) -> None:
        await self._db.execute(
            "UPDATE memory_item SET updated_at = CURRENT_TIMESTAMP(3) WHERE id = %s",
            (memory_id,),
        )

    async def archive_oldest(self, user_id: str) -> None:
        """超出上限时淘汰最久未命中且置信度最低的一条（docs/05 §13.5）。"""

        await self._db.execute(
            "UPDATE memory_item SET status = 'archived' WHERE id = ("
            "  SELECT id FROM ("
            "    SELECT id FROM memory_item WHERE user_id = %s AND status = 'active' "
            "    ORDER BY COALESCE(last_hit_at, created_at) ASC, confidence ASC LIMIT 1"
            "  ) AS victim"
            ")",
            (user_id,),
        )

    async def delete_item(self, user_id: str, memory_id: str) -> int:
        return await self._db.execute(
            "DELETE FROM memory_item WHERE id = %s AND user_id = %s",
            (memory_id, user_id),
        )

    async def clear(self, user_id: str, mem_type: str | None = None) -> int:
        if mem_type:
            return await self._db.execute(
                "DELETE FROM memory_item WHERE user_id = %s AND type = %s",
                (user_id, mem_type),
            )
        return await self._db.execute(
            "DELETE FROM memory_item WHERE user_id = %s",
            (user_id,),
        )

    async def fetch_messages(
        self, conversation_id: str, message_ids: Sequence[str]
    ) -> list[MessageRow]:
        ids = [item for item in message_ids if item]
        if not ids:
            return []
        placeholders = ", ".join(["%s"] * len(ids))
        rows = await self._db.query(
            "SELECT id, role, content, created_at FROM message "
            f"WHERE conversation_id = %s AND deleted = 0 AND id IN ({placeholders}) "
            "ORDER BY created_at ASC",
            (conversation_id, *ids),
        )
        return [_to_message(row) for row in rows]

    async def fetch_range(
        self,
        conversation_id: str,
        from_message_id: str | None,
        to_message_id: str | None,
        limit: int = 40,
    ) -> list[MessageRow]:
        rows = await self._db.query(
            "SELECT m.id, m.role, m.content, m.created_at FROM message m "
            "WHERE m.conversation_id = %s AND m.deleted = 0 "
            "AND m.created_at >= COALESCE("
            "  (SELECT created_at FROM message WHERE id = %s LIMIT 1), '1970-01-01') "
            "AND m.created_at <= COALESCE("
            "  (SELECT created_at FROM message WHERE id = %s LIMIT 1), '2999-12-31') "
            "ORDER BY m.created_at ASC LIMIT %s",
            (conversation_id, from_message_id, to_message_id, limit),
        )
        return [_to_message(row) for row in rows]
