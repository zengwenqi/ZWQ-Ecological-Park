"""去重与更新（docs/04 §8.4 的本地降级实现）。

Qdrant 未启用时无法做 0.90 余弦去重，改用确定性等价规则：
同 key 视为同一条记忆（冲突取新值）；同 value 不同 key 合并为一条。
"""

from __future__ import annotations

import logging
from dataclasses import dataclass, field, replace
from typing import Sequence

from agenthub_ai.infra.ids import ulid
from agenthub_ai.memory.rules import Candidate, normalize_text
from agenthub_ai.memory.store import MemoryRecord, MemoryStore

logger = logging.getLogger(__name__)


@dataclass(slots=True)
class MergeOutcome:
    created: int = 0
    merged: int = 0
    items: list[MemoryRecord] = field(default_factory=list)


async def merge_candidates(
    store: MemoryStore,
    *,
    user_id: str,
    conversation_id: str,
    candidates: Sequence[Candidate],
    max_items: int,
) -> MergeOutcome:
    outcome = MergeOutcome()
    for candidate in candidates:
        existing = await store.find_active_by_key(user_id, candidate.key)
        if existing is None:
            existing = await store.find_active_by_value(user_id, candidate.value)
        if existing is not None:
            outcome.merged += 1
            outcome.items.append(await _merge(store, existing, candidate, conversation_id))
            continue

        if await store.active_count(user_id) >= max_items:
            await store.archive_oldest(user_id)

        record = MemoryRecord(
            id=ulid(),
            user_id=user_id,
            type=candidate.type,
            key=candidate.key,
            value=candidate.value,
            confidence=candidate.confidence,
            status="active",
        )
        await store.insert(record)
        outcome.created += 1
        outcome.items.append(record)
    return outcome


async def _merge(
    store: MemoryStore,
    existing: MemoryRecord,
    candidate: Candidate,
    conversation_id: str,
) -> MemoryRecord:
    same_value = normalize_text(existing.value) == normalize_text(candidate.value)
    if same_value:
        # 内容一致：仅保留较高置信度并刷新更新时间
        if candidate.confidence > existing.confidence:
            await store.update_value(
                existing.id,
                value=existing.value,
                confidence=candidate.confidence,
                conversation_id=conversation_id,
                message_id=candidate.evidence_message_id,
            )
            return replace(existing, confidence=candidate.confidence)
        await store.touch(existing.id)
        return existing

    # 同 key 不同值按冲突处理为更新；同 value 不同 key 保留更具体的已有 key
    value = candidate.value if existing.key == candidate.key else existing.value
    await store.update_value(
        existing.id,
        value=value,
        confidence=max(existing.confidence, candidate.confidence),
        conversation_id=conversation_id,
        message_id=candidate.evidence_message_id,
    )
    return replace(
        existing,
        value=value,
        confidence=max(existing.confidence, candidate.confidence),
    )
