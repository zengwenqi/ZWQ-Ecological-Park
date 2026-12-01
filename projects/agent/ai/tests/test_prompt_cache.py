"""Prompt 启用版本缓存与运行时选择（docs/04 §5.1、docs/05 §13.9）。"""

from __future__ import annotations

import pytest

from agenthub_ai.infra.db import DatabaseUnavailable
from agenthub_ai.prompts.cache import PromptCache
from agenthub_ai.runtime.nodes import RuntimeContext, prepare_node
from agenthub_ai.settings import get_settings


class _Clock:
    def __init__(self) -> None:
        self.now = 1000.0

    def __call__(self) -> float:
        return self.now


class _FakeDatabase:
    """按 prompt_key 返回固定内容，并记录查询次数。"""

    enabled = True

    def __init__(self, mapping: dict[str, str] | None = None, error: Exception | None = None) -> None:
        self.mapping = mapping or {}
        self.error = error
        self.calls: list[str] = []

    async def query(self, sql: str, params: tuple = ()) -> list[dict]:
        key = str(params[0])
        self.calls.append(key)
        if self.error is not None:
            raise self.error
        content = self.mapping.get(key)
        if content is None:
            return []
        return [{"content": content, "version": 3, "hash": "hash-3"}]


@pytest.mark.asyncio
async def test_get_active_caches_content():
    database = _FakeDatabase({"chat.system": "系统模板"})
    cache = PromptCache(database, enabled=True, ttl_s=300)

    first = await cache.get_active("chat.system", "默认")
    second = await cache.get_active("chat.system", "默认")

    assert first == second == "系统模板"
    assert database.calls == ["chat.system"]


@pytest.mark.asyncio
async def test_ttl_expiry_reloads_from_database():
    clock = _Clock()
    database = _FakeDatabase({"chat.system": "系统模板"})
    cache = PromptCache(database, enabled=True, ttl_s=300, clock=clock)

    await cache.get_active("chat.system", "默认")
    clock.now += 299
    await cache.get_active("chat.system", "默认")
    assert database.calls == ["chat.system"]

    clock.now += 2
    await cache.get_active("chat.system", "默认")
    assert database.calls == ["chat.system", "chat.system"]


@pytest.mark.asyncio
async def test_invalidate_specific_key_keeps_others():
    database = _FakeDatabase({"chat.system": "系统模板", "rag.answer": "问答模板"})
    cache = PromptCache(database, enabled=True, ttl_s=300)
    await cache.get_active("chat.system", "默认")
    await cache.get_active("rag.answer", "默认")
    assert len(cache) == 2

    assert cache.invalidate(["chat.system"]) == 1
    assert len(cache) == 1

    await cache.get_active("chat.system", "默认")
    await cache.get_active("rag.answer", "默认")
    assert database.calls == ["chat.system", "rag.answer", "chat.system"]


@pytest.mark.asyncio
async def test_invalidate_empty_clears_all():
    database = _FakeDatabase({"chat.system": "系统模板", "rag.answer": "问答模板"})
    cache = PromptCache(database, enabled=True, ttl_s=300)
    await cache.get_active("chat.system", "默认")
    await cache.get_active("rag.answer", "默认")

    assert cache.invalidate(None) == 2
    assert cache.invalidate([]) == 0
    assert len(cache) == 0


@pytest.mark.asyncio
async def test_database_error_falls_back_without_caching():
    database = _FakeDatabase(error=DatabaseUnavailable("db down"))
    cache = PromptCache(database, enabled=True, ttl_s=300)

    assert await cache.get_active("chat.system", "默认") == "默认"
    assert await cache.get_active("chat.system", "默认") == "默认"
    assert database.calls == ["chat.system", "chat.system"]
    assert len(cache) == 0


@pytest.mark.asyncio
async def test_missing_prompt_falls_back_without_caching():
    database = _FakeDatabase()
    cache = PromptCache(database, enabled=True, ttl_s=300)

    assert await cache.get_active("chat.system", "默认") == "默认"
    assert await cache.get_active("chat.system", "默认") == "默认"
    assert database.calls == ["chat.system", "chat.system"]


@pytest.mark.asyncio
async def test_disabled_cache_does_not_query_database():
    database = _FakeDatabase({"chat.system": "系统模板"})
    cache = PromptCache(database, enabled=False, ttl_s=300)

    assert await cache.get_active("chat.system", "默认") == "默认"
    assert database.calls == []


class _StubPromptCache:
    def __init__(self) -> None:
        self.keys: list[str] = []

    async def get_active(self, prompt_key: str, default: str) -> str:
        self.keys.append(prompt_key)
        return f"TPL:{prompt_key}"


class _Sink:
    async def emit(self, event: str, data: dict) -> None:
        return None


def _ctx() -> RuntimeContext:
    return RuntimeContext(
        sink=_Sink(),
        client=object(),
        settings=get_settings(),
        model="deepseek-chat",
        deadline_at_ms=0,
    )


@pytest.mark.asyncio
async def test_prepare_uses_chat_system_for_fast_route(monkeypatch):
    stub = _StubPromptCache()
    monkeypatch.setattr("agenthub_ai.runtime.nodes.get_prompt_cache", lambda: stub)

    result = await prepare_node({"question": "你好", "route": "fast"}, _ctx())

    assert stub.keys == ["chat.system"]
    assert result["system_prompt"].startswith("TPL:chat.system")


@pytest.mark.asyncio
async def test_prepare_uses_rag_answer_for_deep_route(monkeypatch):
    stub = _StubPromptCache()
    monkeypatch.setattr("agenthub_ai.runtime.nodes.get_prompt_cache", lambda: stub)

    result = await prepare_node({"question": "你好", "route": "deep"}, _ctx())

    assert stub.keys == ["rag.answer"]
    assert result["system_prompt"].startswith("TPL:rag.answer")
