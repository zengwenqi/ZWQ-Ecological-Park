"""I-01 /internal/v1/route：选库短路、降级、阈值与缓存。"""

from __future__ import annotations

import pytest

from agenthub_ai.routing.cache import reset_route_cache
from agenthub_ai.routing.classifier import Classification, ClassificationError

URL = "/internal/v1/route"


@pytest.fixture(autouse=True)
def _reset_cache():
    reset_route_cache()
    yield
    reset_route_cache()


def _payload(**overrides) -> dict:
    payload = {
        "traceId": "trace-route-1",
        "userId": "user-1",
        "conversationId": "conv-1",
        "question": "按上传的手册，退款流程是什么",
        "hasKbSelection": False,
        "attachmentCount": 0,
        "allowedToolCount": 3,
        "history": [{"role": "user", "content": "你好"}],
    }
    payload.update(overrides)
    return payload


def _patch_classifier(monkeypatch, outcome):
    calls: list = []

    async def fake_classify(request, *, client, settings):
        calls.append(request.question)
        if isinstance(outcome, Exception):
            raise outcome
        return outcome

    monkeypatch.setattr("agenthub_ai.api.route.classify", fake_classify)
    monkeypatch.setattr("agenthub_ai.api.route.get_llm_client", lambda: object())
    return calls


def test_route_requires_internal_token(client):
    response = client.post(URL, json=_payload())

    assert response.status_code == 503
    assert response.json()["code"] == 90008


def test_selected_kb_short_circuits_without_model(client, auth_headers, monkeypatch):
    calls = _patch_classifier(monkeypatch, AssertionError("不应调用分类器"))

    response = client.post(URL, json=_payload(hasKbSelection=True), headers=auth_headers)

    body = response.json()
    assert response.status_code == 200
    assert body["code"] == 0
    assert body["data"]["route"] == "deep"
    assert body["data"]["intent"] == "knowledge_qa"
    assert body["data"]["reason"] == "selected_kb"
    assert body["data"]["confidence"] == 1.0
    assert body["data"]["cacheHit"] is False
    assert calls == []


def test_high_confidence_maps_to_deep(client, auth_headers, monkeypatch):
    _patch_classifier(monkeypatch, Classification("knowledge_qa", 0.9, "文档问题"))

    response = client.post(URL, json=_payload(), headers=auth_headers)

    data = response.json()["data"]
    assert data["route"] == "deep"
    assert data["intent"] == "knowledge_qa"
    assert data["reason"] == "classifier"
    assert data["confidence"] == 0.9
    assert isinstance(data["latencyMs"], int)


def test_low_confidence_falls_back_to_fast(client, auth_headers, monkeypatch):
    _patch_classifier(monkeypatch, Classification("knowledge_qa", 0.5, "不确定"))

    response = client.post(URL, json=_payload(), headers=auth_headers)

    data = response.json()["data"]
    assert data["route"] == "fast"
    assert data["intent"] == "knowledge_qa"
    assert data["reason"] == "rule_fallback"
    assert data["confidence"] == 0.5


def test_tool_task_without_tools_falls_back(client, auth_headers, monkeypatch):
    _patch_classifier(monkeypatch, Classification("tool_task", 0.9, "查订单"))

    response = client.post(URL, json=_payload(allowedToolCount=0), headers=auth_headers)

    data = response.json()["data"]
    assert data["route"] == "fast"
    assert data["intent"] == "general_qa"
    assert data["reason"] == "rule_fallback"


def test_classification_failure_degrades_to_fast(client, auth_headers, monkeypatch):
    _patch_classifier(monkeypatch, ClassificationError("分类超时"))

    response = client.post(URL, json=_payload(), headers=auth_headers)

    body = response.json()
    assert response.status_code == 200
    assert body["code"] == 0
    assert body["data"]["route"] == "fast"
    assert body["data"]["reason"] == "degraded"
    assert body["data"]["intent"] == "general_qa"
    assert body["data"]["confidence"] == 0.0


def test_second_identical_request_hits_cache(client, auth_headers, monkeypatch):
    calls = _patch_classifier(monkeypatch, Classification("general_qa", 0.88, "通用问答"))

    first = client.post(URL, json=_payload(), headers=auth_headers).json()["data"]
    second = client.post(URL, json=_payload(), headers=auth_headers).json()["data"]

    assert first["cacheHit"] is False
    assert second["cacheHit"] is True
    assert second["route"] == first["route"] == "fast"
    assert len(calls) == 1


def test_time_sensitive_question_bypasses_cache(client, auth_headers, monkeypatch):
    calls = _patch_classifier(monkeypatch, Classification("chitchat", 0.9, "闲聊"))

    first = client.post(URL, json=_payload(question="现在几点了"), headers=auth_headers).json()["data"]
    second = client.post(URL, json=_payload(question="现在几点了"), headers=auth_headers).json()["data"]

    assert first["cacheHit"] is False
    assert second["cacheHit"] is False
    assert len(calls) == 2


def test_invalid_body_returns_400(client, auth_headers):
    payload = _payload()
    payload.pop("hasKbSelection")

    response = client.post(URL, json=payload, headers=auth_headers)

    assert response.status_code == 400
    assert response.json()["code"] == 400


class FakeL2:
    def __init__(self) -> None:
        self.data: dict = {}
        self.set_calls = 0

    async def get(self, key):
        return self.data.get(key)

    async def set(self, key, value):
        self.data[key] = value
        self.set_calls += 1


def test_redis_l2_hit_promotes_to_l1(client, auth_headers, monkeypatch):
    calls = _patch_classifier(monkeypatch, Classification("knowledge_qa", 0.9, "文档问题"))
    fake_l2 = FakeL2()
    monkeypatch.setattr("agenthub_ai.api.route.get_redis_cache", lambda: fake_l2)

    first = client.post(URL, json=_payload(), headers=auth_headers).json()["data"]
    assert first["cacheHit"] is False
    assert fake_l2.set_calls == 1
    assert fake_l2.data

    reset_route_cache()  # 清空 L1，强制命中 L2
    second = client.post(URL, json=_payload(), headers=auth_headers).json()["data"]

    assert second["cacheHit"] is True
    assert second["route"] == "deep"
    assert len(calls) == 1
