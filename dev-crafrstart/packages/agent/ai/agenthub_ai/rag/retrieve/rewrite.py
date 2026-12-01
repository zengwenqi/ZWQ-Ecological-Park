"""查询改写与同义词扩展（docs/04 §7.2）。

指代、省略或短问句依赖上下文时才触发改写；LLM 改写失败、超时或输出非法一律
回退原问题，保证不依赖模型也能稳定工作。同义词扩展只产出稀疏路查询词，
不参与稠密检索，与契约「keywords 仅用于 BM25」保持一致。
"""

from __future__ import annotations

import asyncio
import hashlib
import json
import logging
import re
import time
from collections import OrderedDict
from collections.abc import Callable, Sequence
from dataclasses import dataclass, field
from typing import Any

logger = logging.getLogger(__name__)

# 指代词：命中即认为问题依赖上下文，需要改写补全（docs/04 §7.2 触发条件 1）
PRONOUN_PATTERN = re.compile(
    r"(?:这个|那个|这些|那些|它们|它|上面|前面|上述|该文档|该公司|此|该)"
)
_WHITESPACE_RE = re.compile(r"\s+")

MAX_KEYWORDS = 5

_LLM_SYSTEM = "你是检索查询改写器，只输出 JSON，不解释。"
_LLM_PROMPT = """将用户问题改写为可独立检索的查询，补全指代与省略，不添加原文没有的信息。

最近对话：
<history>{history}</history>

用户问题：<question>{question}</question>

只输出 JSON：{{"rewritten":"...","keywords":["...","..."]}}"""


@dataclass(slots=True, frozen=True)
class RewriteResult:
    """改写结果；`method` 取 none / llm，`degraded` 记录 LLM 回退原因。"""

    query: str
    keywords: list[str] = field(default_factory=list)
    method: str = "none"
    triggered: bool = False
    degraded: str | None = None
    cache_hit: bool = False


class RewriteCache:
    """有界 LRU + 单条 TTL，只缓存 LLM 改写结果（docs/04 §7.2）。"""

    def __init__(
        self,
        max_entries: int = 256,
        ttl_s: float = 600.0,
        clock: Callable[[], float] = time.monotonic,
    ) -> None:
        self._max_entries = max_entries
        self._ttl_s = ttl_s
        self._clock = clock
        self._entries: OrderedDict[str, tuple[float, RewriteResult]] = OrderedDict()

    def get(self, key: str) -> RewriteResult | None:
        entry = self._entries.get(key)
        if entry is None:
            return None
        expires_at, value = entry
        if expires_at <= self._clock():
            self._entries.pop(key, None)
            return None
        self._entries.move_to_end(key)
        return value

    def set(self, key: str, value: RewriteResult) -> None:
        self._entries[key] = (self._clock() + self._ttl_s, value)
        self._entries.move_to_end(key)
        while len(self._entries) > self._max_entries:
            self._entries.popitem(last=False)

    def clear(self) -> None:
        self._entries.clear()

    def __len__(self) -> int:
        return len(self._entries)


def _normalize(text: str) -> str:
    return _WHITESPACE_RE.sub(" ", (text or "").strip())


def needs_rewrite(query: str, history: Sequence[str], *, min_chars: int = 12) -> bool:
    """指代、短问句（有历史轮次）或省略型名词短语触发改写（docs/04 §7.2）。"""

    text = _normalize(query)
    if not text:
        return False
    if PRONOUN_PATTERN.search(text):
        return True
    if len(text) < min_chars and any(_normalize(item) for item in history):
        return True
    return False


def parse_llm_rewrite(
    text: str,
    *,
    original: str,
    max_chars: int,
    max_keywords: int = MAX_KEYWORDS,
) -> tuple[str, list[str]] | None:
    """解析 LLM 输出；长度超限或结构非法返回 None，由调用方回退原问题。"""

    raw = (text or "").strip()
    if raw.startswith("```"):
        raw = re.sub(r"^```[a-zA-Z]*\s*", "", raw)
        raw = re.sub(r"\s*```$", "", raw)
    try:
        payload = json.loads(raw)
    except json.JSONDecodeError:
        return None
    if not isinstance(payload, dict):
        return None
    rewritten = _normalize(payload.get("rewritten"))
    if not rewritten or len(rewritten) > max_chars:
        return None
    keywords: list[str] = []
    for item in payload.get("keywords") or []:
        if not isinstance(item, str):
            continue
        keyword = _normalize(item)
        if not keyword or keyword in keywords:
            continue
        keywords.append(keyword)
        if len(keywords) >= max_keywords:
            break
    return rewritten, keywords


def _cache_key(query: str, history: Sequence[str]) -> str:
    last_turn = ""
    for item in reversed(history):
        text = _normalize(item)
        if text:
            last_turn = text
            break
    raw = f"{_normalize(query).lower()}|{last_turn.lower()}"
    return hashlib.sha256(raw.encode("utf-8")).hexdigest()


async def llm_rewrite(
    query: str,
    history: Sequence[str],
    client: Any,
    *,
    timeout_s: float,
    max_chars: int,
    max_keywords: int = MAX_KEYWORDS,
) -> tuple[str, list[str]]:
    """调用模型改写；由调用方负责异常与非法输出回退。"""

    dialogue = "\n".join(f"- {_normalize(item)}" for item in history if _normalize(item))
    messages = [
        {"role": "system", "content": _LLM_SYSTEM},
        {
            "role": "user",
            "content": _LLM_PROMPT.format(history=dialogue or "（无）", question=_normalize(query)),
        },
    ]
    completion = await asyncio.wait_for(
        client.complete_chat(messages, max_tokens=200, temperature=0.0, timeout_s=timeout_s),
        timeout_s,
    )
    parsed = parse_llm_rewrite(
        getattr(completion, "text", ""),
        original=query,
        max_chars=max_chars,
        max_keywords=max_keywords,
    )
    if parsed is None:
        raise ValueError("rewrite_output_invalid")
    return parsed


async def rewrite_query(
    query: str,
    *,
    enabled: bool = False,
    llm_enabled: bool = False,
    llm: Any | None = None,
    history: Sequence[str] = (),
    history_turns: int = 2,
    min_chars: int = 12,
    max_multiplier: float = 2.0,
    timeout_s: float = 3.0,
    max_keywords: int = MAX_KEYWORDS,
    cache: RewriteCache | None = None,
) -> RewriteResult:
    """按触发条件做查询改写；未触发、未开启或模型不可用时返回原问题。"""

    original = _normalize(query)
    if not enabled or not original:
        return RewriteResult(query=query, method="none")

    turns = [_normalize(item) for item in history if _normalize(item)]
    if history_turns > 0:
        turns = turns[-history_turns:]
    triggered = needs_rewrite(original, turns, min_chars=min_chars)
    if not triggered or not llm_enabled or llm is None or not getattr(llm, "available", False):
        return RewriteResult(query=query, method="none", triggered=triggered)

    key = _cache_key(original, turns)
    if cache is not None:
        cached = cache.get(key)
        if cached is not None:
            return RewriteResult(
                query=cached.query,
                keywords=list(cached.keywords),
                method=cached.method,
                triggered=True,
                cache_hit=True,
            )

    max_chars = max(len(original), int(len(original) * max_multiplier)) if max_multiplier > 0 else len(original)
    try:
        rewritten, keywords = await llm_rewrite(
            original,
            turns,
            llm,
            timeout_s=timeout_s,
            max_chars=max_chars,
            max_keywords=max_keywords,
        )
    except Exception as exc:  # noqa: BLE001 - 任何失败都回退原问题
        logger.warning(
            "rewrite_llm_failed: %s",
            exc,
            extra={"event": "rewrite_llm_failed", "queryChars": len(original), "historyCount": len(turns)},
        )
        return RewriteResult(query=query, method="none", triggered=True, degraded="rewrite_failed")

    result = RewriteResult(query=rewritten, keywords=keywords, method="llm", triggered=True)
    if cache is not None:
        cache.set(key, result)
    return result


def expand_synonyms(
    query: str,
    synonyms: dict[str, Sequence[str]] | None,
    *,
    limit: int = 5,
) -> tuple[list[str], list[str]]:
    """按同义词表扩展查询词，返回 (扩展词, 命中词)，去重保序。

    只保留原问题中尚未出现的词，避免重复加权；`limit <= 0` 时不扩展。
    """

    text = _normalize(query).lower()
    terms: list[str] = []
    matched: list[str] = []
    if not text or limit <= 0 or not synonyms:
        return terms, matched
    for key, values in synonyms.items():
        word = _normalize(str(key)).lower()
        if not word or word not in text:
            continue
        matched.append(str(key))
        for value in values or ():
            term = _normalize(str(value))
            if not term or term.lower() in text or term in terms:
                continue
            terms.append(term)
            if len(terms) >= limit:
                return terms, matched
    return terms, matched


def merge_keywords(
    first: Sequence[str],
    second: Sequence[str],
    *,
    limit: int = MAX_KEYWORDS,
) -> list[str]:
    """合并两批查询词并去重截断，保持先后顺序。"""

    merged: list[str] = []
    for item in [*first, *second]:
        word = _normalize(item)
        if not word or word in merged:
            continue
        merged.append(word)
        if len(merged) >= limit:
            break
    return merged


def build_expansion_text(query: str, keywords: Sequence[str]) -> str:
    """构造稀疏扩展路查询词：原问题 + 改写关键词/同义词；无扩展词时返回空串。"""

    words = merge_keywords([], keywords)
    if not words:
        return ""
    return f"{_normalize(query)} {' '.join(words)}".strip()


_cache: RewriteCache | None = None


def get_rewrite_cache(ttl_s: float = 600.0) -> RewriteCache:
    global _cache
    if _cache is None:
        _cache = RewriteCache(ttl_s=ttl_s)
    return _cache


def reset_rewrite_cache() -> None:
    """测试与配置热更新时重建缓存。"""

    global _cache
    _cache = None
