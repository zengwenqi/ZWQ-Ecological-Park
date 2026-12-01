"""查询分解（docs/04 §7.13）。

规则优先：按显式分隔符与并列连接词切分复合问题，控制子查询数量与最短长度；
可选 LLM 分解仅在配置开启时尝试，超时、异常或输出非法一律回退规则结果，
保证不依赖模型也能稳定工作。
"""

from __future__ import annotations

import asyncio
import json
import logging
import re
from dataclasses import dataclass
from typing import Any, Sequence

logger = logging.getLogger(__name__)

# 强分隔符：句子边界与分号，切开不会丢失语义
_STRONG_SPLIT = re.compile(r"[；;？?。!！\n]+")
# 并列连接词：仅当切出的每一段都达到最短长度时才采用，避免把词内「和/与/及」误切
_WEAK_SPLIT = re.compile(r"(?:另外|此外|同时|以及|并且|还有|顺便|和|与|及)")
_LEADING = re.compile(r"^(?:那么|请问|以及|并且|同时|还有|另外|此外|和|与|及|、)+")

_LLM_SYSTEM = "你是检索查询分解器，只输出 JSON，不解释。"
_LLM_PROMPT = """把复合问题拆成最多 {max_queries} 个可独立检索的中文子查询。
要求：
1. 每个子查询保留原问题中的限定条件，不添加原问题没有的信息。
2. 简单问题不要拆分，直接返回原问题。
3. 只输出 JSON：{{"queries":["...","..."]}}

用户问题：<question>{question}</question>"""


@dataclass(slots=True, frozen=True)
class Decomposition:
    """分解结果；`method` 取 none / rule / llm，`degraded` 仅记录 LLM 回退。"""

    queries: list[str]
    method: str = "none"
    degraded: str | None = None


def _normalize(text: str) -> str:
    return " ".join((text or "").split())


def _clean(piece: str) -> str:
    text = _normalize(piece)
    text = _LEADING.sub("", text)
    return text.strip(" ，,、；;。.？?！!")


def _dedupe(items: Sequence[str], *, max_queries: int) -> list[str]:
    unique: list[str] = []
    seen: set[str] = set()
    for item in items:
        if not item or item in seen:
            continue
        seen.add(item)
        unique.append(item)
    if len(unique) > max_queries:
        # 超出上限的尾段合并进最后一个子查询，避免直接丢弃语义
        unique = unique[: max_queries - 1] + [" ".join(unique[max_queries - 1 :])]
    return unique


def rule_decompose(query: str, *, max_queries: int = 3, min_sub_chars: int = 4) -> list[str]:
    """规则分解；无法稳定拆成两段及以上时返回空列表，由调用方沿用原问题。"""

    text = _normalize(query)
    if not text:
        return []
    queries: list[str] = []
    for segment in _STRONG_SPLIT.split(text):
        cleaned = _clean(segment)
        if not cleaned:
            continue
        pieces = [_clean(item) for item in _WEAK_SPLIT.split(cleaned)]
        pieces = [item for item in pieces if item]
        if len(pieces) >= 2 and all(len(item) >= min_sub_chars for item in pieces):
            queries.extend(pieces)
        else:
            queries.append(cleaned)
    unique = _dedupe(queries, max_queries=max_queries)
    if len(unique) < 2:
        return []
    return unique


def parse_llm_queries(text: str, *, max_queries: int) -> list[str]:
    """解析 LLM 输出的 JSON；容忍 ```json 围栏与纯数组。"""

    raw = (text or "").strip()
    if raw.startswith("```"):
        raw = re.sub(r"^```[a-zA-Z]*\s*", "", raw)
        raw = re.sub(r"\s*```$", "", raw)
    try:
        payload = json.loads(raw)
    except json.JSONDecodeError:
        return []
    if isinstance(payload, dict):
        items = payload.get("queries")
    else:
        items = payload
    if not isinstance(items, list):
        return []
    cleaned = [_clean(item) for item in items if isinstance(item, str)]
    return _dedupe([item for item in cleaned if item], max_queries=max_queries)


async def llm_decompose(
    query: str,
    client: Any,
    *,
    max_queries: int,
    timeout_s: float,
) -> list[str]:
    """调用模型做分解；由调用方负责异常回退。"""

    messages = [
        {"role": "system", "content": _LLM_SYSTEM},
        {
            "role": "user",
            "content": _LLM_PROMPT.format(max_queries=max_queries, question=query),
        },
    ]
    completion = await asyncio.wait_for(
        client.complete_chat(messages, max_tokens=200, temperature=0.0, timeout_s=timeout_s),
        timeout_s,
    )
    return parse_llm_queries(getattr(completion, "text", ""), max_queries=max_queries)


async def decompose_query(
    query: str,
    *,
    enabled: bool = True,
    max_queries: int = 3,
    min_chars: int = 12,
    min_sub_chars: int = 4,
    llm_enabled: bool = False,
    llm: Any | None = None,
    timeout_s: float = 3.0,
) -> Decomposition:
    """返回用于多路召回的子查询；关闭、问题过短或无法拆分时保持单路。"""

    text = _normalize(query)
    if not enabled or len(text) < min_chars:
        return Decomposition([query], method="none")

    rules = rule_decompose(text, max_queries=max_queries, min_sub_chars=min_sub_chars)
    if len(rules) < 2:
        return Decomposition([query], method="none")

    if llm_enabled and llm is not None and getattr(llm, "available", False):
        try:
            proposed = await llm_decompose(text, llm, max_queries=max_queries, timeout_s=timeout_s)
        except Exception as exc:  # noqa: BLE001 - 任何失败都回退规则结果
            logger.warning(
                "decompose_llm_failed: %s",
                exc,
                extra={"event": "decompose_llm_failed", "queryChars": len(text)},
            )
            return Decomposition(rules, method="rule", degraded="decompose_failed")
        valid = [item for item in proposed if len(item) >= min_sub_chars]
        valid = _dedupe(valid, max_queries=max_queries)
        if len(valid) >= 2:
            return Decomposition(valid, method="llm")
        logger.warning(
            "decompose_llm_invalid",
            extra={"event": "decompose_llm_invalid", "queryCount": len(proposed)},
        )
        return Decomposition(rules, method="rule", degraded="decompose_failed")

    return Decomposition(rules, method="rule")
