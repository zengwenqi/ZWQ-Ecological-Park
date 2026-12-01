"""SSE 对话流骨架：鉴权、帧格式、事件顺序与路由。"""

from __future__ import annotations

import json


def parse_sse(text: str) -> list[dict]:
    events: list[dict] = []
    for block in text.split("\n\n"):
        block = block.strip()
        if not block or block.startswith(":"):
            continue
        event_type = None
        event_id = None
        data = None
        for line in block.splitlines():
            field, _, value = line.partition(":")
            value = value.lstrip(" ")
            if field == "event":
                event_type = value
            elif field == "id":
                event_id = int(value)
            elif field == "data":
                data = json.loads(value)
        events.append({"id": event_id, "event": event_type, "data": data})
    return events


def stream(client, payload: dict, auth_headers: dict[str, str]) -> list[dict]:
    with client.stream(
        "POST",
        "/internal/v1/chat/stream",
        json=payload,
        headers={**auth_headers, "Accept": "text/event-stream"},
    ) as response:
        assert response.status_code == 200
        assert response.headers["content-type"].startswith("text/event-stream")
        assert response.headers["X-Accel-Buffering"] == "no"
        return parse_sse("".join(response.iter_text()))


def test_chat_stream_requires_internal_token(client, chat_payload):
    response = client.post("/internal/v1/chat/stream", json=chat_payload)

    assert response.status_code == 503
    assert response.json()["code"] == 90008


def test_chat_stream_event_sequence(client, chat_payload, auth_headers):
    events = stream(client, chat_payload, auth_headers)
    types = [event["event"] for event in events]

    assert types[0] == "start"
    assert types[1] == "route"
    assert types[-2] == "usage"
    assert types[-1] == "done"
    assert [event["id"] for event in events] == list(range(1, len(events) + 1))

    start = events[0]["data"]
    assert start["requestId"] == "req-1"
    assert start["messageId"] == "msg-assistant-1"
    assert start["conversationId"] == "conv-1"
    assert start["runId"] is None
    assert start["route"] == "fast"

    route = events[1]["data"]
    assert route == {"route": "fast", "reason": "rule_fallback", "confidence": 0.5}

    deltas = "".join(event["data"]["delta"] for event in events if event["event"] == "token")
    assert chat_payload["content"] in deltas
    assert all(event["data"]["delta"] for event in events if event["event"] == "token")

    usage = events[-2]["data"]
    assert usage["inputTokens"] > 0
    assert usage["outputTokens"] > 0
    assert usage["cost"] == 0

    done = events[-1]["data"]
    assert done["finishReason"] == "stop"
    assert done["messageId"] == "msg-assistant-1"
    assert done["durationMs"] >= 0


def test_chat_stream_routes_deep_when_kb_selected(client, chat_payload, auth_headers):
    payload = {**chat_payload, "kbIds": ["kb-1"]}
    events = stream(client, payload, auth_headers)

    assert events[1]["data"] == {"route": "deep", "reason": "selected_kb", "confidence": 1.0}
    assert events[0]["data"]["route"] == "deep"


def test_chat_stream_manual_fast_mode(client, chat_payload, auth_headers):
    payload = {**chat_payload, "mode": "fast", "kbIds": ["kb-1"]}
    events = stream(client, payload, auth_headers)

    assert events[1]["data"] == {"route": "fast", "reason": "manual", "confidence": 1.0}


def test_chat_stream_rejects_blank_content(client, chat_payload, auth_headers):
    payload = {**chat_payload, "content": "   "}
    response = client.post("/internal/v1/chat/stream", json=payload, headers=auth_headers)

    assert response.status_code == 400
    body = response.json()
    assert body["code"] == 400
    assert body["message"] == "请求参数不合法"
