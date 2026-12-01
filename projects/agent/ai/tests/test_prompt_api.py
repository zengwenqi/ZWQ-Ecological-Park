"""I-23 Prompt 缓存失效接口（docs/05 §13.9）。"""

from __future__ import annotations

from agenthub_ai.api import prompts


class _FakeCache:
    def __init__(self) -> None:
        self.calls: list[list[str]] = []

    def invalidate(self, keys=None) -> int:
        self.calls.append(list(keys or []))
        return 2


def test_invalidate_requires_internal_token(client):
    response = client.post("/internal/v1/prompts/cache/invalidate", json={"keys": []})

    assert response.status_code == 503
    body = response.json()
    assert body["code"] == 90008
    assert body["message"] == "内部令牌无效"


def test_invalidate_without_keys_clears_all(client, auth_headers, monkeypatch):
    cache = _FakeCache()
    monkeypatch.setattr(prompts, "get_prompt_cache", lambda: cache)

    response = client.post(
        "/internal/v1/prompts/cache/invalidate",
        json={"traceId": "trace-prompt-1"},
        headers={**auth_headers, "X-Trace-Id": "trace-prompt-1"},
    )

    assert response.status_code == 200
    assert response.headers["X-Trace-Id"] == "trace-prompt-1"
    body = response.json()
    assert body["code"] == 0
    assert body["data"] == {"invalidated": 2}
    assert cache.calls == [[]]


def test_invalidate_with_keys_passes_prompt_keys(client, auth_headers, monkeypatch):
    cache = _FakeCache()
    monkeypatch.setattr(prompts, "get_prompt_cache", lambda: cache)

    response = client.post(
        "/internal/v1/prompts/cache/invalidate",
        json={"traceId": "trace-prompt-2", "keys": ["chat.system", "rag.answer"]},
        headers=auth_headers,
    )

    assert response.status_code == 200
    assert response.json()["data"] == {"invalidated": 2}
    assert cache.calls == [["chat.system", "rag.answer"]]
