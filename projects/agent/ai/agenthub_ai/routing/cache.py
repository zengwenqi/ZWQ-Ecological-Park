"""路由结果缓存：进程内 LRU + Redis 二级缓存（docs/04 §4.6）。

Redis 不可用或超时时自动降级为纯进程内 LRU，不阻塞路由决策。
"""

from __future__ import annotations

import hashlib
import json
import logging
import re
import time
from collections import OrderedDict
from collections.abc import Callable
from typing import Any

from agenthub_ai.api.schemas import RouteResult
from agenthub_ai.settings import Settings, get_settings

logger = logging.getLogger(__name__)

_WHITESPACE_RE = re.compile(r"\s+")
_TRAILING_PUNCT_RE = re.compile(r"[，。！？；：、,.!?;:]+$")

# 时效性问题不缓存，避免把过期结论当成实时答案
_TIME_SENSITIVE_WORDS = (
    "今天",
    "现在",
    "最新",
    "目前",
    "实时",
    "刚刚",
    "本周",
    "本月",
    "今年",
    "股价",
    "天气",
)

_CACHE_PREFIX = "agenthub:route:"


def normalize_question(question: str) -> str:
    """去首尾空白、合并连续空白、英文小写、去掉末尾标点。"""

    text = _WHITESPACE_RE.sub(" ", question.strip()).lower()
    return _TRAILING_PUNCT_RE.sub("", text)


def is_cacheable(question: str) -> bool:
    normalized = normalize_question(question)
    if not normalized:
        return False
    return not any(word in normalized for word in _TIME_SENSITIVE_WORDS)


def build_cache_key(question: str, has_kb_selection: bool, tool_count: int) -> str:
    raw = f"{normalize_question(question)}|{int(has_kb_selection)}|{tool_count}"
    digest = hashlib.sha256(raw.encode("utf-8")).hexdigest()
    return f"{_CACHE_PREFIX}{digest}"


class RouteCache:
    """有界 LRU + 单条 TTL；只做内存操作，不涉及 IO。"""

    def __init__(
        self,
        max_entries: int = 1000,
        ttl_s: float = 60.0,
        clock: Callable[[], float] = time.monotonic,
    ) -> None:
        self._max_entries = max_entries
        self._ttl_s = ttl_s
        self._clock = clock
        self._entries: OrderedDict[str, tuple[float, RouteResult]] = OrderedDict()
        self._hits = 0
        self._misses = 0

    def get(self, key: str) -> RouteResult | None:
        entry = self._entries.get(key)
        if entry is None:
            self._misses += 1
            return None
        expires_at, value = entry
        if expires_at <= self._clock():
            self._entries.pop(key, None)
            self._misses += 1
            return None
        self._entries.move_to_end(key)
        self._hits += 1
        return value

    def set(self, key: str, value: RouteResult) -> None:
        self._entries[key] = (self._clock() + self._ttl_s, value)
        self._entries.move_to_end(key)
        while len(self._entries) > self._max_entries:
            self._entries.popitem(last=False)

    def clear(self) -> None:
        self._entries.clear()
        self._hits = 0
        self._misses = 0

    @property
    def stats(self) -> tuple[int, int]:
        """返回 (hits, misses)。"""

        return self._hits, self._misses

    def __len__(self) -> int:
        return len(self._entries)


_cache: RouteCache | None = None


def get_route_cache() -> RouteCache:
    global _cache
    if _cache is None:
        cfg = get_settings().routing
        _cache = RouteCache(max_entries=cfg.cache_max_entries, ttl_s=cfg.cache_ttl_s)
    return _cache


def reset_route_cache() -> None:
    """测试与配置热更新时重建缓存。"""

    global _cache
    _cache = None


class RedisRouteCache:
    """Redis 二级缓存；任何异常都按未命中处理，并短暂熔断避免拖慢请求。"""

    def __init__(
        self,
        client: Any,
        ttl_s: float = 600.0,
        retry_interval_s: float = 30.0,
        clock: Callable[[], float] = time.monotonic,
    ) -> None:
        self._client = client
        self._ttl_s = ttl_s
        self._retry_interval_s = retry_interval_s
        self._clock = clock
        self._disabled_until = 0.0

    def _available(self) -> bool:
        return self._clock() >= self._disabled_until

    def _degrade(self, action: str, exc: Exception) -> None:
        self._disabled_until = self._clock() + self._retry_interval_s
        logger.warning(
            "route_cache_redis_failed (%s): %s",
            action,
            exc,
            extra={"event": "route_cache_redis_failed"},
        )

    async def get(self, key: str) -> RouteResult | None:
        if not self._available():
            return None
        try:
            raw = await self._client.get(key)
        except Exception as exc:  # noqa: BLE001 - 缓存故障不能影响主链路
            self._degrade("get", exc)
            return None
        if not raw:
            return None
        try:
            return RouteResult.model_validate_json(raw)
        except (ValueError, json.JSONDecodeError) as exc:
            logger.warning(
                "route_cache_bad_payload: %s",
                exc,
                extra={"event": "route_cache_bad_payload"},
            )
            return None

    async def set(self, key: str, value: RouteResult, ttl_s: float | None = None) -> None:
        if not self._available():
            return
        ttl = int(ttl_s or self._ttl_s)
        try:
            await self._client.set(key, value.model_dump_json(), ex=ttl)
        except Exception as exc:  # noqa: BLE001
            self._degrade("set", exc)

    async def close(self) -> None:
        try:
            await self._client.aclose()
        except Exception as exc:  # noqa: BLE001
            logger.warning(
                "route_cache_redis_close_failed: %s",
                exc,
                extra={"event": "route_cache_redis_close_failed"},
            )


def create_redis_cache(settings: Settings | None = None) -> RedisRouteCache | None:
    cfg = settings or get_settings()
    if not cfg.redis.enabled:
        return None

    import redis.asyncio as redis_async

    client = redis_async.Redis(
        host=cfg.redis.host,
        port=cfg.redis.port,
        db=cfg.redis.db,
        password=cfg.redis.password or None,
        socket_connect_timeout=cfg.redis.timeout_s,
        socket_timeout=cfg.redis.timeout_s,
        decode_responses=True,
    )
    return RedisRouteCache(
        client,
        ttl_s=cfg.routing.cache_redis_ttl_s,
        retry_interval_s=cfg.redis.retry_interval_s,
    )


_redis_cache: RedisRouteCache | None = None
_redis_initialized = False


def get_redis_cache() -> RedisRouteCache | None:
    global _redis_cache, _redis_initialized
    if not _redis_initialized:
        _redis_cache = create_redis_cache()
        _redis_initialized = True
    return _redis_cache


async def close_route_cache() -> None:
    """应用关闭时释放 Redis 连接池。"""

    global _redis_cache, _redis_initialized
    if _redis_cache is not None:
        await _redis_cache.close()
    _redis_cache = None
    _redis_initialized = False
