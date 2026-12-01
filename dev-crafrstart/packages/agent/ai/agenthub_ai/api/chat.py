"""对话流入口：POST /internal/v1/chat/stream（docs/05 §13.2）。"""

from __future__ import annotations

import asyncio
import logging

from fastapi import APIRouter, Depends
from fastapi.responses import StreamingResponse

from agenthub_ai.api.deps import require_internal_token
from agenthub_ai.api.schemas import ChatStreamRequest
from agenthub_ai.runtime.engine import run_turn
from agenthub_ai.runtime.events import EventSink
from agenthub_ai.settings import get_settings

router = APIRouter(prefix="/internal/v1", tags=["internal"])
logger = logging.getLogger(__name__)


@router.post(
    "/chat/stream",
    dependencies=[Depends(require_internal_token)],
    response_class=StreamingResponse,
)
async def chat_stream(payload: ChatStreamRequest) -> StreamingResponse:
    settings = get_settings()
    logger.info(
        "chat_stream_start",
        extra={
            "event": "chat_start",
            "userId": payload.userId,
            "conversationId": payload.conversationId,
            "requestId": payload.requestId,
            "mode": payload.mode,
            "model": payload.model or settings.default_model,
            "contentLength": len(payload.content),
            "kbCount": len(payload.kbIds),
            "attachmentCount": len(payload.attachmentDocIds),
            "allowedToolCount": len(payload.allowedTools),
            "deadlineAt": payload.deadlineAt,
        },
    )

    sink = EventSink(heartbeat_interval_s=settings.heartbeat_interval_s)
    producer = asyncio.create_task(run_turn(payload, sink, settings))
    logger.info(
        "chat_producer_started",
        extra={"event": "chat_producer_started", "requestId": payload.requestId},
    )

    async def frames():
        logger.info(
            "chat_stream_opened",
            extra={"event": "chat_stream_opened", "requestId": payload.requestId},
        )
        try:
            async for frame in sink.stream():
                yield frame
        except asyncio.CancelledError:
            logger.info(
                "chat_stream_client_cancelled",
                extra={
                    "event": "chat_stream_client_cancelled",
                    "requestId": payload.requestId,
                    "emittedEvents": sink.emitted,
                },
            )
            raise
        finally:
            # 客户端断开或正常结束时统一取消上游，满足「断连即取消」
            producer.cancel()
            try:
                await producer
            except asyncio.CancelledError:
                pass
            except Exception:
                logger.exception(
                    "chat_producer_failed",
                    extra={"event": "chat_producer_failed", "requestId": payload.requestId},
                )
            logger.info(
                "chat_stream_closed",
                extra={
                    "event": "chat_stream_closed",
                    "requestId": payload.requestId,
                    "producerCancelled": producer.cancelled(),
                    "emittedEvents": sink.emitted,
                },
            )

    return StreamingResponse(
        frames(),
        media_type="text/event-stream",
        headers={
            "Cache-Control": "no-cache",
            "Connection": "keep-alive",
            "X-Accel-Buffering": "no",
        },
    )
