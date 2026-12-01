"""短期记忆滚动摘要（docs/04 §8.2、docs/05 §13.5 I-08）。

Python 只生成摘要文本，水位与 `conversation.summary` 由 Java 写回。
"""

from __future__ import annotations

import logging
import re
from dataclasses import dataclass
from typing import Sequence

from agenthub_ai.llm.deepseek import DeepSeekClient, LLMError
from agenthub_ai.memory.store import MessageRow
from agenthub_ai.runtime.state import estimate_tokens
from agenthub_ai.settings import Settings

logger = logging.getLogger(__name__)

_MAX_DIALOGUE_CHARS = 6000
_LOW_QUALITY = ("这段对话", "以上对话", "本段对话")
_SENTENCE_END = re.compile(r"[。！？!?；;\n]")

_SUMMARY_PROMPT = (
    "把以下对话压缩为不超过 {max_tokens} token 的摘要，供后续对话使用。\n\n"
    "必须保留：\n"
    "1. 已确认的事实与结论\n"
    "2. 用户明确的偏好与约束\n"
    "3. 尚未解决的问题\n"
    "4. 关键实体（人名、系统名、编号）\n\n"
    "必须丢弃：寒暄、重复确认、与主题无关的插话。\n\n"
    "输出纯文本，分点陈述，不使用 Markdown 标题。"
)


class SummaryError(Exception):
    """摘要生成失败，由接口映射为 20014。"""


@dataclass(slots=True)
class SummaryResult:
    summary: str
    input_tokens: int
    output_tokens: int
    model: str
    truncated: bool = False
    source: str = "llm"


def _dialogue(messages: Sequence[MessageRow]) -> str:
    """从最近消息向前收集，超出预算时丢弃更早的轮次。"""

    blocks: list[str] = []
    used = 0
    for message in reversed(messages):
        block = f"[{message.role}] {message.content.strip()}"
        if used + len(block) > _MAX_DIALOGUE_CHARS:
            break
        blocks.append(block)
        used += len(block) + 1
    return "\n".join(reversed(blocks))


def _clip(summary: str, max_chars: int) -> tuple[str, bool]:
    """按句子边界截断到预算内，返回文本与是否发生截断。"""

    if len(summary) <= max_chars:
        return summary, False
    window = summary[:max_chars]
    last = 0
    for match in _SENTENCE_END.finditer(window):
        last = match.end()
    clipped = window[:last].strip() if last else window.strip()
    return clipped, True


def _extractive(messages: Sequence[MessageRow], max_chars: int) -> str:
    """无模型时的兜底：保留最近若干轮原文要点。"""

    parts: list[str] = []
    used = 0
    for message in reversed(messages):
        text = message.content.strip().replace("\n", " ")
        if not text:
            continue
        block = f"{'用户' if message.role == 'user' else '助手'}：{text}"
        if used + len(block) > max_chars - 20:
            break
        parts.append(block)
        used += len(block) + 1
    if not parts:
        return ""
    return "（本地摘要）\n" + "\n".join(reversed(parts))


async def summarize(
    messages: Sequence[MessageRow],
    *,
    previous_summary: str,
    max_tokens: int,
    client: DeepSeekClient,
    settings: Settings,
) -> SummaryResult:
    if not messages:
        raise SummaryError("会话消息为空，无法生成摘要")

    model = settings.default_model
    if not client.available:
        summary, truncated = _clip(_extractive(messages, max_tokens), max_tokens)
        return SummaryResult(
            summary=summary,
            input_tokens=estimate_tokens(_dialogue(messages)),
            output_tokens=estimate_tokens(summary),
            model="local-fallback",
            truncated=truncated,
            source="rule",
        )

    dialogue = _dialogue(messages)
    user_prompt = f"<dialogue>\n{dialogue}\n</dialogue>"
    if previous_summary.strip():
        user_prompt = (
            f"<previous_summary>\n{previous_summary.strip()}\n</previous_summary>\n\n" + user_prompt
        )
    system_prompt = _SUMMARY_PROMPT.format(max_tokens=max_tokens)

    result = await _call_once(
        client,
        messages=[
            {"role": "system", "content": system_prompt},
            {"role": "user", "content": user_prompt},
        ],
        max_tokens=max_tokens,
        settings=settings,
        model=model,
    )
    if any(marker in result.text for marker in _LOW_QUALITY):
        logger.info("summary_low_quality_retry", extra={"event": "summary_low_quality_retry"})
        result = await _call_once(
            client,
            messages=[
                {"role": "system", "content": system_prompt},
                {
                    "role": "user",
                    "content": "不要使用“这段对话”等元描述，直接分点陈述要点。\n\n" + user_prompt,
                },
            ],
            max_tokens=max_tokens,
            settings=settings,
            model=model,
        )

    summary, truncated = _clip(result.text.strip(), max_tokens)
    if not summary:
        raise SummaryError("模型返回空摘要")
    return SummaryResult(
        summary=summary,
        input_tokens=result.input_tokens or estimate_tokens(user_prompt),
        output_tokens=result.output_tokens or estimate_tokens(summary),
        model=result.model or model,
        truncated=truncated,
    )


async def _call_once(
    client: DeepSeekClient,
    *,
    messages: list[dict[str, str]],
    max_tokens: int,
    settings: Settings,
    model: str,
):
    try:
        return await client.complete_chat(
            messages,
            model=model,
            max_tokens=max_tokens,
            temperature=0.0,
            timeout_s=settings.memory.summary_timeout_s,
        )
    except LLMError as exc:
        raise SummaryError(exc.message) from exc
