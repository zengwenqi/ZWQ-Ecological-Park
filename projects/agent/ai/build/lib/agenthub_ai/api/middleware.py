"""HTTP 中间件：traceId 注入、响应头回传与访问日志。"""

from __future__ import annotations

import logging
import re
import time
import uuid

from starlette.datastructures import Headers, MutableHeaders
from starlette.types import ASGIApp, Message, Receive, Scope, Send

from agenthub_ai.infra.logging import request_id_var, trace_id_var

logger = logging.getLogger("agenthub_ai.access")

_TRACE_PATTERN = re.compile(r"^[A-Za-z0-9_-]{1,64}$")
_STREAM_PATH = "/internal/v1/chat/stream"


def _pick_trace_id(raw: str | None) -> str:
    if raw and _TRACE_PATTERN.match(raw):
        return raw
    return uuid.uuid4().hex


class TraceMiddleware:
    """纯 ASGI 实现，避免 BaseHTTPMiddleware 干扰 SSE 分帧。"""

    def __init__(self, app: ASGIApp) -> None:
        self.app = app

    async def __call__(self, scope: Scope, receive: Receive, send: Send) -> None:
        if scope["type"] != "http":
            await self.app(scope, receive, send)
            return

        headers = Headers(scope=scope)
        trace_id = _pick_trace_id(headers.get("x-trace-id"))
        request_id = headers.get("x-request-id") or ""
        trace_token = trace_id_var.set(trace_id)
        request_token = request_id_var.set(request_id)
        started = time.perf_counter()
        path = scope.get("path", "")
        status_holder = {"status": 500}

        async def send_wrapper(message: Message) -> None:
            if message["type"] == "http.response.start":
                status_holder["status"] = message["status"]
                response_headers = MutableHeaders(scope=message)
                response_headers["X-Trace-Id"] = trace_id
                if path == _STREAM_PATH:
                    response_headers["X-Accel-Buffering"] = "no"
            await send(message)

        try:
            await self.app(scope, receive, send_wrapper)
        finally:
            duration_ms = int((time.perf_counter() - started) * 1000)
            logger.info(
                "%s %s %s %dms",
                scope.get("method", ""),
                path,
                status_holder["status"],
                duration_ms,
                extra={
                    "event": "http_request",
                    "method": scope.get("method", ""),
                    "path": path,
                    "status": status_holder["status"],
                    "durationMs": duration_ms,
                },
            )
            trace_id_var.reset(trace_token)
            request_id_var.reset(request_token)
