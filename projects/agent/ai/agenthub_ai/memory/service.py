"""记忆业务编排：摘要、抽取、删除与清空（docs/05 §13.5）。"""

from __future__ import annotations

import logging

from agenthub_ai.api.schemas import (
    MemoryExtractRequest,
    MemoryExtractResult,
    MemoryItemResult,
    MemorySummaryRequest,
    MemorySummaryResult,
)
from agenthub_ai.infra.db import DatabaseUnavailable
from agenthub_ai.infra.errors import ApiError
from agenthub_ai.llm.deepseek import DeepSeekClient
from agenthub_ai.memory.dedupe import merge_candidates
from agenthub_ai.memory.extract import extract_candidates
from agenthub_ai.memory.store import MemoryStore
from agenthub_ai.memory.summary import SummaryError, summarize
from agenthub_ai.settings import Settings

logger = logging.getLogger(__name__)


async def run_summary(
    payload: MemorySummaryRequest,
    *,
    store: MemoryStore,
    client: DeepSeekClient,
    settings: Settings,
) -> MemorySummaryResult:
    try:
        messages = await store.fetch_range(
            payload.conversationId,
            payload.fromMessageId,
            payload.toMessageId,
            limit=40,
        )
    except DatabaseUnavailable as exc:
        raise ApiError(20014, "会话消息读取失败") from exc

    try:
        result = await summarize(
            messages,
            previous_summary=payload.previousSummary or "",
            max_tokens=payload.maxTokens,
            client=client,
            settings=settings,
        )
    except SummaryError as exc:
        raise ApiError(20014, str(exc)[:200]) from exc

    covers_up_to = payload.toMessageId or (messages[-1].id if messages else None)
    logger.info(
        "memory_summary",
        extra={
            "event": "memory_summary",
            "conversationId": payload.conversationId,
            "messageCount": len(messages),
            "inputTokens": result.input_tokens,
            "outputTokens": result.output_tokens,
            "model": result.model,
        },
    )
    return MemorySummaryResult(
        summary=result.summary,
        tokensIn=result.input_tokens,
        tokensOut=result.output_tokens,
        coversUpToMessageId=covers_up_to,
        model=result.model,
        truncated=result.truncated,
    )


async def run_extraction(
    payload: MemoryExtractRequest,
    *,
    store: MemoryStore,
    client: DeepSeekClient,
    settings: Settings,
) -> MemoryExtractResult:
    try:
        if not await store.is_memory_enabled(payload.userId):
            logger.info(
                "memory_extract_disabled",
                extra={"event": "memory_extract_disabled", "userId": payload.userId},
            )
            return MemoryExtractResult()
        messages = await store.fetch_messages(payload.conversationId, payload.messageIds)
    except DatabaseUnavailable as exc:
        raise ApiError(50006, "记忆存储不可用") from exc

    missing = max(0, len(payload.messageIds) - len(messages))
    if not messages:
        return MemoryExtractResult(skipped=missing)

    # 契约 8.3 要求置信度 ≥ 0.70 才入库，请求值只能抬高门槛
    threshold = max(payload.minConfidence, settings.memory.extract_min_confidence)
    outcome = await extract_candidates(
        messages,
        client=client,
        settings=settings,
        min_confidence=threshold,
    )
    try:
        merged = await merge_candidates(
            store,
            user_id=payload.userId,
            conversation_id=payload.conversationId,
            candidates=outcome.candidates,
            max_items=settings.memory.max_items,
        )
    except DatabaseUnavailable as exc:
        raise ApiError(50006, "记忆写入失败") from exc

    logger.info(
        "memory_extract",
        extra={
            "event": "memory_extract",
            "userId": payload.userId,
            "conversationId": payload.conversationId,
            "messageCount": len(messages),
            "createdCount": merged.created,
            "mergedCount": merged.merged,
            "skippedCount": outcome.skipped + missing,
            "source": outcome.source,
        },
    )
    return MemoryExtractResult(
        created=merged.created,
        merged=merged.merged,
        skipped=outcome.skipped + missing,
        items=[
            MemoryItemResult(
                id=record.id,
                type=record.type,
                key=record.key,
                value=record.value,
                confidence=record.confidence,
            )
            for record in merged.items
        ],
    )


async def delete_item(
    store: MemoryStore,
    *,
    user_id: str,
    memory_id: str,
) -> None:
    try:
        affected = await store.delete_item(user_id, memory_id)
    except DatabaseUnavailable as exc:
        raise ApiError(50006, "记忆删除失败") from exc
    if affected <= 0:
        raise ApiError(50003, "记忆不存在或不属于当前用户")
    logger.info(
        "memory_deleted",
        extra={"event": "memory_deleted", "userId": user_id, "memoryId": memory_id},
    )


async def clear_items(
    store: MemoryStore,
    *,
    user_id: str,
    mem_type: str | None,
) -> int:
    try:
        deleted = await store.clear(user_id, mem_type)
    except DatabaseUnavailable as exc:
        raise ApiError(50006, "记忆清空失败") from exc
    logger.info(
        "memory_cleared",
        extra={"event": "memory_cleared", "userId": user_id, "deleted": deleted},
    )
    return deleted
