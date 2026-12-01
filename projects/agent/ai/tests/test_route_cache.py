"""路由缓存：归一化、缓存键、TTL、LRU 淘汰与 Redis 二级缓存。"""

from __future__ import annotations

import pytest

from agenthub_ai.api.schemas import RouteResult
from agenthub_ai.routing.cache import (
    RedisRouteCache,
    RouteCache,
    build_cache_key,
    get_route_cache,
    is_cacheable,
    normalize_question,
    reset_route_cache,
)


class FakeClock:
    def __init__(self) -> None:
        self.now = 1000.0

    def __call__(self) -> float:
        return self.now

    def advance(self, seconds: float) -> None:
        self.now += seconds


def _result(intent: str = "general_qa") -> RouteResult:
    return RouteResult(route="fast", intent=intent, confidence=0.9, reason="classifier", latencyMs=12)


def test_normalize_question():
    assert normalize_question("  退款   流程是什么？ ") == "退款 流程是什么"
    assert normalize_question("How To Reset Password!") == "how to reset password"
    assert normalize_question("...") == ""


def test_time_sensitive_question_not_cacheable():
    assert is_cacheable("退款流程是什么")
    assert not is_cacheable("现在几点了")
    assert not is_cacheable("最新的公告")
    assert not is_cacheable("   ")


def test_cache_key_is_stable_and_sensitive_to_inputs():
    base = build_cache_key("退款 流程是什么？", False, 3)

    assert base == build_cache_key(" 退款   流程是什么 ", False, 3)
    assert base.startswith("agenthub:route:")
    assert len(base) == len("agenthub:route:") + 64
    assert base != build_cache_key("退款 流程是什么", True, 3)
    assert base != build_cache_key("退款 流程是什么", False, 2)
    assert base != build_cache_key("退款流程是什么", False, 3)


def test_cache_hit_and_ttl_expiry():
    clock = FakeClock()
    cache = RouteCache(max_entries=10, ttl_s=60, clock=clock)
    key = build_cache_key("退款流程", False, 0)

    cache.set(key, _result())
    assert cache.get(key) is not None

    clock.advance(59)
    assert cache.get(key) is not None

    clock.advance(2)
    assert cache.get(key) is None
    assert len(cache) == 0


def test_lru_evicts_oldest_and_refreshes_on_get():
    clock = FakeClock()
    cache = RouteCache(max_entries=2, ttl_s=60, clock=clock)

    cache.set("k1", _result("chitchat"))
    cache.set("k2", _result("general_qa"))
    assert cache.get("k1") is not None  # k1 变为最近使用

    cache.set("k3", _result("knowledge_qa"))

    assert cache.get("k2") is None
    assert cache.get("k1") is not None
    assert cache.get("k3") is not None
    assert len(cache) == 2


def test_stats_count_hits_and_misses():
    clock = FakeClock()
    cache = RouteCache(max_entries=2, ttl_s=10, clock=clock)
    cache.set("k1", _result())

    cache.get("k1")
    cache.get("missing")
    clock.advance(11)
    cache.get("k1")

    assert cache.stats == (1, 2)


def test_route_cache_singleton_rebuilds_after_reset():
    reset_route_cache()
    first = get_route_cache()
    assert get_route_cache() is first

    reset_route_cache()
    assert get_route_cache() is not first


class FakeRedis:
    def __init__(self) -> None:
        self.data: dict[str, str] = {}
        self.ttls: list[int | None] = []
        self.calls = 0
        self.fail = False
        self.closed = False

    async def get(self, key: str):
        self.calls += 1
        if self.fail:
            raise RuntimeError("redis down")
        return self.data.get(key)

    async def set(self, key: str, value: str, *, ex: int | None = None):
        self.calls += 1
        if self.fail:
            raise RuntimeError("redis down")
        self.data[key] = value
        self.ttls.append(ex)

    async def aclose(self):
        self.closed = True


@pytest.mark.asyncio
async def test_redis_cache_roundtrip_and_ttl():
    client = FakeRedis()
    cache = RedisRouteCache(client, ttl_s=600)
    result = _result("knowledge_qa")

    await cache.set("k1", result)
    loaded = await cache.get("k1")

    assert loaded is not None
    assert loaded.intent == "knowledge_qa"
    assert client.ttls == [600]


@pytest.mark.asyncio
async def test_redis_cache_ignores_bad_payload():
    client = FakeRedis()
    client.data["k1"] = "not-json"
    cache = RedisRouteCache(client)

    assert await cache.get("k1") is None


@pytest.mark.asyncio
async def test_redis_failure_opens_circuit_then_recovers():
    clock = FakeClock()
    client = FakeRedis()
    client.fail = True
    cache = RedisRouteCache(client, ttl_s=600, retry_interval_s=30, clock=clock)

    assert await cache.get("k1") is None
    calls_after_failure = client.calls
    assert await cache.get("k1") is None
    assert client.calls == calls_after_failure  # 熔断期间不再访问 Redis

    clock.advance(31)
    client.fail = False
    assert await cache.get("k1") is None
    assert client.calls == calls_after_failure + 1


@pytest.mark.asyncio
async def test_redis_cache_close_releases_client():
    client = FakeRedis()

    await RedisRouteCache(client).close()

    assert client.closed is True
