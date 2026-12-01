"""本地占位生成：未配置模型密钥或深度路径尚未接入时使用。"""

from __future__ import annotations

import asyncio
import logging

from agenthub_ai.api.schemas import ChatStreamRequest
from agenthub_ai.runtime.events import EventSink
from agenthub_ai.settings import Settings

logger = logging.getLogger(__name__)


def build_stub_answer(
    request: ChatStreamRequest,
    settings: Settings,
    *,
    route: str,
    reason: str,
) -> str:
    prefix = settings.mock.answer_prefix
    if route == "deep":
        return (
            f"{prefix}已识别为深度路径（{reason}）。已收到问题：{request.content}。"
            "检索与工具编排将在 M3/M4 接入，当前返回本地占位回答。"
        )
    return (
        f"{prefix}已收到问题：{request.content}。"
        "未配置 DEEPSEEK_API_KEY，当前返回本地占位回答。"
    )


async def stream_stub(
    request: ChatStreamRequest,
    sink: EventSink,
    settings: Settings,
    *,
    route: str,
    reason: str,
) -> str:
    """按 mock 配置切片发射 token，返回完整占位文本。"""

    answer = build_stub_answer(request, settings, route=route, reason=reason)
    chunk_size = settings.mock.chunk_chars
    interval_s = settings.mock.chunk_interval_ms / 1000

    for offset in range(0, len(answer), chunk_size):
        if interval_s > 0:
            await asyncio.sleep(interval_s)
        await sink.emit("token", {"delta": answer[offset : offset + chunk_size]})

    logger.info(
        "stub_answer_emitted",
        extra={
            "event": "stub_answer_emitted",
            "route": route,
            "reason": reason,
            "answerLength": len(answer),
        },
    )
    return answer
