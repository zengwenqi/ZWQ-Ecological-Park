"""SSE 事件发射器：严格保序、心跳、背压与 Schema 校验（docs/04 §3.6）。"""

from __future__ import annotations

import asyncio
import contextlib
import json
import logging
from typing import Any, AsyncIterator

logger = logging.getLogger(__name__)

# 各事件必填字段，与 docs/05 §11 对齐
_REQUIRED: dict[str, tuple[str, ...]] = {
    "start": (
        "requestId",
        "messageId",
        "conversationId",
        "runId",
        "route",
        "mode",
        "model",
        "startedAt",
    ),
    "route": ("route", "reason", "confidence"),
    "token": ("delta",),
    "tool_call": ("callId", "tool", "server", "arguments", "startedAt"),
    "tool_result": ("callId", "tool", "status", "durationMs", "summary", "truncated"),
    "workspace_change": (
        "changeId",
        "conversationId",
        "op",
        "path",
        "status",
        "additions",
        "deletions",
        "revertible",
    ),
    "citation": ("index", "docId", "chunkId", "title", "page", "score", "snippet"),
    "memory": ("items",),
    "usage": ("inputTokens", "outputTokens", "cost"),
    "workflow_node": ("runId", "nodeId", "name", "status", "attempt", "durationMs"),
    "error": ("code", "message", "retryable"),
    "done": ("finishReason", "durationMs", "messageId", "inputTokens", "outputTokens"),
}

_MAX_LENGTH: dict[tuple[str, str], int] = {
    ("route", "reason"): 64,
    ("token", "delta"): 512,
    ("tool_result", "summary"): 500,
    ("citation", "snippet"): 300,
    ("error", "message"): 200,
}

_PING = object()
_CLOSE = object()


def _dump(payload: dict[str, Any]) -> str:
    return json.dumps(payload, ensure_ascii=False, separators=(",", ":"))


def validate_event(event_type: str, payload: dict[str, Any]) -> None:
    """开发期强校验：字段缺失或超长直接暴露为代码错误。"""

    required = _REQUIRED.get(event_type)
    if required is None:
        raise ValueError(f"未知事件类型: {event_type}")
    missing = [key for key in required if key not in payload]
    if missing:
        raise ValueError(f"事件 {event_type} 缺少字段: {','.join(missing)}")

    if event_type == "token" and not payload["delta"]:
        raise ValueError("token.delta 不允许为空字符串")

    for (name, field), limit in _MAX_LENGTH.items():
        if name != event_type:
            continue
        value = payload.get(field)
        if isinstance(value, str) and len(value) > limit:
            raise ValueError(f"{name}.{field} 超过 {limit} 字符")

    if event_type == "tool_call":
        arguments = _dump(payload["arguments"]).encode("utf-8")
        if len(arguments) > 2048:
            raise ValueError("tool_call.arguments 超过 2KB")


class EventSink:
    """单写协程 + 有界队列，保证帧不被交错且具备背压。"""

    def __init__(self, heartbeat_interval_s: float = 15.0, queue_size: int = 256) -> None:
        self._queue: asyncio.Queue[Any] = asyncio.Queue(maxsize=queue_size)
        self._heartbeat_interval_s = heartbeat_interval_s
        self._next_id = 1
        self._closed = False
        self._delta_total = 0
        self._lock = asyncio.Lock()
        logger.info(
            "sse_sink_created",
            extra={
                "event": "sse_sink_created",
                "queueMaxSize": queue_size,
                "heartbeatIntervalS": heartbeat_interval_s,
            },
        )

    @property
    def closed(self) -> bool:
        return self._closed

    @property
    def emitted(self) -> int:
        """已分配的事件序号，即 done 的 id。"""

        return self._next_id - 1

    async def emit(self, event_type: str, payload: dict[str, Any]) -> None:
        validate_event(event_type, payload)
        async with self._lock:
            if self._closed:
                logger.info(
                    "sse_emit_after_close",
                    extra={
                        "event": "sse_emit_after_close",
                        "eventType": event_type,
                        "emittedEvents": self.emitted,
                    },
                )
                raise RuntimeError("事件流已关闭")
            event_id = self._next_id
            self._next_id += 1
        await self._queue.put((event_id, event_type, _dump(payload)))
        self._log_emit(event_id, event_type, payload)

    def _log_emit(self, event_id: int, event_type: str, payload: dict[str, Any]) -> None:
        """记录每次发射，token 只记长度，避免日志中出现回答正文。"""

        extra: dict[str, Any] = {
            "event": "sse_emit",
            "eventId": event_id,
            "eventType": event_type,
            "queueSize": self._queue.qsize(),
        }
        if event_type == "token":
            length = len(payload["delta"])
            self._delta_total += length
            extra["deltaLength"] = length
            extra["deltaTotal"] = self._delta_total
        elif event_type == "route":
            extra["reason"] = payload.get("reason")
        elif event_type == "done":
            extra["finishReason"] = payload.get("finishReason")
        elif event_type == "error":
            extra["code"] = payload.get("code")
        logger.info("sse_emit", extra=extra)

    async def close(self) -> None:
        if self._closed:
            logger.info(
                "sse_close_ignored",
                extra={"event": "sse_close_ignored", "emittedEvents": self.emitted},
            )
            return
        self._closed = True
        logger.info(
            "sse_close",
            extra={
                "event": "sse_close",
                "emittedEvents": self.emitted,
                "deltaTotal": self._delta_total,
                "queueSize": self._queue.qsize(),
            },
        )
        try:
            self._queue.put_nowait(_CLOSE)
        except asyncio.QueueFull:
            await self._queue.put(_CLOSE)

    async def _heartbeat_loop(self) -> None:
        while True:
            await asyncio.sleep(self._heartbeat_interval_s)
            try:
                self._queue.put_nowait(_PING)
            except asyncio.QueueFull:
                # 背压时跳过本次心跳，避免阻塞事件生产
                logger.info(
                    "sse_heartbeat_skipped",
                    extra={"event": "sse_heartbeat_skipped", "queueSize": self._queue.qsize()},
                )
                continue
            logger.info(
                "sse_heartbeat",
                extra={"event": "sse_heartbeat", "queueSize": self._queue.qsize()},
            )

    async def stream(self) -> AsyncIterator[bytes]:
        heartbeat = asyncio.create_task(self._heartbeat_loop())
        completed = False
        logger.info(
            "sse_stream_start",
            extra={
                "event": "sse_stream_start",
                "queueMaxSize": self._queue.maxsize,
                "heartbeatIntervalS": self._heartbeat_interval_s,
            },
        )
        try:
            while True:
                item = await self._queue.get()
                if item is _CLOSE:
                    completed = True
                    break
                if item is _PING:
                    yield b": ping\n\n"
                    continue
                event_id, event_type, data = item
                frame = f"event: {event_type}\nid: {event_id}\ndata: {data}\n\n"
                yield frame.encode("utf-8")
        finally:
            logger.info(
                "sse_stream_end",
                extra={
                    "event": "sse_stream_end",
                    "emittedEvents": self.emitted,
                    "streamCompleted": completed,
                    "deltaTotal": self._delta_total,
                    "queueSize": self._queue.qsize(),
                },
            )
            heartbeat.cancel()
            with contextlib.suppress(asyncio.CancelledError):
                await heartbeat
