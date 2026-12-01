"""Prompt 启用版本缓存（docs/04 §5.1、docs/05 §13.9）。

Python 只读 `prompt_version` 表，进程内缓存 5 分钟；Java 发布/回滚后调用 I-23
主动清除。DB 不可用或未命中时回退调用方默认文案，失败结果不缓存。
"""

from __future__ import annotations

import logging
import time
from collections.abc import Callable, Sequence
from typing import Any

from agenthub_ai.infra.db import DatabaseUnavailable, get_database
from agenthub_ai.settings import Settings, get_settings

logger = logging.getLogger(__name__)


class PromptCache:
    """按模板键缓存启用版本内容，TTL 到期后重新读库。"""

    def __init__(
        self,
        database: Any = None,
        *,
        enabled: bool = True,
        ttl_s: float = 300.0,
        clock: Callable[[], float] = time.monotonic,
    ) -> None:
        self._database = database
        self._enabled = enabled
        self._ttl_s = ttl_s
        self._clock = clock
        self._entries: dict[str, tuple[float, str]] = {}

    async def get_active(self, prompt_key: str, default: str) -> str:
        """取启用版本内容；未启用、未命中或读库失败时返回 `default`。"""

        key = (prompt_key or "").strip()
        if not self._enabled or not key:
            return default

        now = self._clock()
        cached = self._entries.get(key)
        if cached is not None:
            if cached[0] > now:
                return cached[1]
            self._entries.pop(key, None)

        database = self._database
        if database is None or not getattr(database, "enabled", True):
            return default
        try:
            rows = await database.query(
                "SELECT content, version, hash FROM prompt_version "
                "WHERE prompt_key = %s AND status = 'active' "
                "ORDER BY version DESC LIMIT 1",
                (key,),
            )
        except DatabaseUnavailable as exc:
            logger.warning(
                "prompt_cache_load_failed: %s",
                exc,
                extra={"event": "prompt_cache_load_failed", "promptKey": key},
            )
            return default

        if not rows:
            return default
        content = str(rows[0].get("content") or "")
        if not content.strip():
            return default

        self._entries[key] = (now + self._ttl_s, content)
        logger.info(
            "prompt_resolved",
            extra={
                "event": "prompt_resolved",
                "promptKey": key,
                "version": rows[0].get("version"),
                "hash": rows[0].get("hash"),
            },
        )
        return content

    def invalidate(self, keys: Sequence[str] | None = None) -> int:
        """清除缓存：空列表清空全部并返回清除条数，指定键返回请求键数。"""

        if not keys:
            removed = len(self._entries)
            self._entries.clear()
            return removed
        targets = {(key or "").strip() for key in keys}
        targets.discard("")
        for key in targets:
            self._entries.pop(key, None)
        return len(targets)

    @property
    def enabled(self) -> bool:
        return self._enabled

    def __len__(self) -> int:
        return len(self._entries)


_cache: PromptCache | None = None


def get_prompt_cache(settings: Settings | None = None) -> PromptCache:
    global _cache
    if _cache is None:
        cfg = (settings or get_settings()).prompt
        _cache = PromptCache(
            get_database(),
            enabled=cfg.enabled,
            ttl_s=cfg.cache_ttl_s,
        )
    return _cache


def reset_prompt_cache() -> None:
    """测试与配置热更新时重建缓存。"""

    global _cache
    _cache = None
