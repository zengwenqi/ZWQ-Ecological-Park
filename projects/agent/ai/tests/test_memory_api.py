"""I-08~I-11 记忆内部接口：鉴权、响应包裹与错误码。"""

from __future__ import annotations

import json

import pytest

from agenthub_ai.memory.store import MemoryRecord, MessageRow
from fake_memory import FakeCompletionClient, FakeMemoryStore

EXTRACT_URL = "/internal/v1/memory/extract"
SUMMARY_URL = "/internal/v1/memory/summary"
CLEAR_URL = "/internal/v1/memory/items"


def _patch(monkeypatch, store, client) -> None:
    monkeypatch.setattr("agenthub_ai.api.memory.get_memory_store", lambda: store)
    monkeypatch.setattr("agenthub_ai.api.memory.get_llm_client", lambda: client)


def test_memory_endpoints_require_internal_token(client):
    response = client.post(EXTRACT_URL, json={"userId": "u", "conversationId": "c", "messageIds": ["m"]})

    assert response.status_code == 503
    assert response.json()["code"] == 90008


def test_extract_endpoint_returns_envelope(client, auth_headers, monkeypatch):
    store = FakeMemoryStore(
        messages=[MessageRow(id="msg-1", role="user", content="请用简洁的回答。")]
    )
    client_stub = FakeCompletionClient(
        json.dumps(
            {
                "items": [
                    {
                        "type": "preference",
                        "key": "回答风格",
                        "value": "偏好先给结论",
                        "confidence": 0.9,
                        "evidence_message_id": "msg-1",
                    }
                ]
            },
            ensure_ascii=False,
        )
    )
    _patch(monkeypatch, store, client_stub)

    response = client.post(
        EXTRACT_URL,
        headers=auth_headers,
        json={
            "traceId": "trace-1",
            "userId": "user-1",
            "conversationId": "conv-1",
            "messageIds": ["msg-1"],
            "minConfidence": 0.6,
        },
    )

    body = response.json()
    assert response.status_code == 200
    assert body["code"] == 0
    assert body["data"]["created"] == 1
    assert body["data"]["items"][0]["key"] == "回答风格"
    assert body["timestamp"] > 0


def test_summary_endpoint_returns_text(client, auth_headers, monkeypatch):
    store = FakeMemoryStore(
        messages=[
            MessageRow(id="msg-1", role="user", content="差旅住宿标准是多少"),
            MessageRow(id="msg-2", role="assistant", content="一线城市 600 元"),
        ]
    )
    _patch(monkeypatch, store, FakeCompletionClient("用户在询问差旅住宿标准。"))

    response = client.post(
        SUMMARY_URL,
        headers=auth_headers,
        json={
            "userId": "user-1",
            "conversationId": "conv-1",
            "fromMessageId": "msg-1",
            "toMessageId": "msg-2",
            "maxTokens": 500,
        },
    )

    data = response.json()["data"]
    assert data["summary"] == "用户在询问差旅住宿标准。"
    assert data["coversUpToMessageId"] == "msg-2"
    assert data["truncated"] is False


def test_delete_item_returns_204_or_40003(client, auth_headers, monkeypatch):
    store = FakeMemoryStore()
    store.records.append(
        MemoryRecord(
            id="mem-1", user_id="user-1", type="fact", key="个人信息", value="A",
            confidence=0.9, status="active",
        )
    )
    _patch(monkeypatch, store, FakeCompletionClient())

    ok = client.delete(
        f"/internal/v1/memory/items/mem-1",
        params={"userId": "user-1"},
        headers=auth_headers,
    )
    assert ok.status_code == 204
    assert ok.content == b""

    missing = client.delete(
        "/internal/v1/memory/items/mem-404",
        params={"userId": "user-1"},
        headers=auth_headers,
    )
    assert missing.status_code == 200
    assert missing.json()["code"] == 50003


def test_clear_items_returns_deleted_count(client, auth_headers, monkeypatch):
    store = FakeMemoryStore()
    store.records.extend(
        [
            MemoryRecord(
                id="mem-1", user_id="user-1", type="fact", key="个人信息", value="A",
                confidence=0.9, status="active",
            ),
            MemoryRecord(
                id="mem-2", user_id="user-1", type="preference", key="回答风格", value="B",
                confidence=0.8, status="active",
            ),
        ]
    )
    _patch(monkeypatch, store, FakeCompletionClient())

    response = client.delete(
        CLEAR_URL,
        params={"userId": "user-1", "type": "fact"},
        headers=auth_headers,
    )

    assert response.json()["data"] == {"deleted": 1}
    assert [item.id for item in store.records] == ["mem-2"]
