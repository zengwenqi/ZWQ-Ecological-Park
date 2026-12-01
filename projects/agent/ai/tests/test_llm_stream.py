"""DeepSeek 流式解析与快速路径节点。"""

from __future__ import annotations

import json
import time

import pytest
import httpx

from agenthub_ai.llm.deepseek import DeepSeekClient, LLMError, StreamChunk, parse_stream_line
from agenthub_ai.runtime import engine as engine_module
from agenthub_ai.runtime.engine import resolve_model
from agenthub_ai.runtime.nodes import RuntimeContext, fast_llm_node
from agenthub_ai.runtime.state import initial_state
from agenthub_ai.settings import ModelProfileSettings, ModelRoutingSettings, Settings
from test_chat_stream import parse_sse


class FakeSink:
    def __init__(self) -> None:
        self.events: list[tuple[str, dict]] = []

    async def emit(self, event_type: str, payload: dict) -> None:
        self.events.append((event_type, payload))


class FakeClient:
    def __init__(self, chunks: list[StreamChunk]) -> None:
        self._chunks = chunks
        self.messages: list[dict[str, str]] | None = None
        self.kwargs: dict | None = None

    async def stream_chat(self, messages, *, model=None, **kwargs):
        self.messages = messages
        self.kwargs = {"model": model, **kwargs}
        for chunk in self._chunks:
            yield chunk


def test_parse_stream_line_extracts_delta():
    chunk = parse_stream_line('data: {"choices":[{"delta":{"content":"你好"},"finish_reason":null}]}')

    assert chunk == StreamChunk(delta="你好")


def test_parse_stream_line_extracts_usage():
    chunk = parse_stream_line(
        'data: {"choices":[],"usage":{"prompt_tokens":12,"completion_tokens":34}}'
    )

    assert chunk is not None
    assert chunk.input_tokens == 12
    assert chunk.output_tokens == 34


def test_parse_stream_line_ignores_non_data():
    assert parse_stream_line(": ping") is None
    assert parse_stream_line("data: [DONE]") is None
    assert parse_stream_line("data: not-json") is None


@pytest.mark.asyncio
async def test_deepseek_client_streams_openai_compatible_sse():
    sse = (
        'data: {"choices":[{"delta":{"content":"你好"},"finish_reason":null}]}\n\n'
        'data: {"choices":[{"delta":{"content":"，世界"},"finish_reason":"stop"}]}\n\n'
        'data: {"choices":[],"usage":{"prompt_tokens":7,"completion_tokens":2}}\n\n'
        "data: [DONE]\n\n"
    )
    transport = httpx.MockTransport(
        lambda request: httpx.Response(200, text=sse, headers={"content-type": "text/event-stream"})
    )
    settings = Settings()
    settings.llm.api_key = "test-key"
    client = DeepSeekClient(settings, transport=transport)

    chunks = [chunk async for chunk in client.stream_chat([{"role": "user", "content": "你好"}])]

    assert "".join(chunk.delta for chunk in chunks) == "你好，世界"
    assert any(chunk.finish_reason == "stop" for chunk in chunks)
    assert chunks[-1].input_tokens == 7
    assert chunks[-1].output_tokens == 2


def test_resolve_model_keeps_requested_when_routing_disabled():
    settings = Settings()
    settings.model_routing = ModelRoutingSettings(enabled=False)

    model, profile, reason = resolve_model("deepseek-reasoner", settings)

    assert (model, profile, reason) == ("deepseek-reasoner", None, "routing_disabled")


def test_resolve_model_falls_back_when_not_allowed():
    settings = Settings()
    profile = ModelProfileSettings(max_tokens=1024)
    settings.model_routing = ModelRoutingSettings(
        enabled=True,
        allowed_models=["deepseek-chat"],
        profiles={"deepseek-chat": profile},
    )

    model, got, reason = resolve_model("deepseek-reasoner", settings)

    assert model == settings.default_model
    assert got is profile
    assert reason == "not_allowed"


def test_resolve_model_returns_profile_for_allowed_model():
    settings = Settings()
    profile = ModelProfileSettings(max_tokens=2048, temperature=0.1, supports_temperature=False)
    settings.model_routing = ModelRoutingSettings(
        enabled=True,
        allowed_models=["deepseek-reasoner"],
        profiles={"deepseek-reasoner": profile},
    )

    model, got, reason = resolve_model("deepseek-reasoner", settings)

    assert (model, got, reason) == ("deepseek-reasoner", profile, "routed")


@pytest.mark.asyncio
async def test_stream_chat_omits_temperature_for_reasoner_profile():
    captured: dict = {}

    def handler(request: httpx.Request) -> httpx.Response:
        captured["payload"] = json.loads(request.content)
        return httpx.Response(
            200,
            text=(
                'data: {"choices":[{"delta":{"content":"好"},"finish_reason":"stop"}]}\n\n'
                "data: [DONE]\n\n"
            ),
            headers={"content-type": "text/event-stream"},
        )

    settings = Settings()
    settings.llm.api_key = "test-key"
    client = DeepSeekClient(settings, transport=httpx.MockTransport(handler))

    chunks = [
        chunk
        async for chunk in client.stream_chat(
            [{"role": "user", "content": "hi"}],
            model="deepseek-reasoner",
            max_tokens=2048,
            temperature=0.1,
            supports_temperature=False,
        )
    ]

    payload = captured["payload"]
    assert payload["model"] == "deepseek-reasoner"
    assert payload["max_tokens"] == 2048
    assert "temperature" not in payload
    assert chunks[0].delta == "好"


@pytest.mark.asyncio
async def test_fast_llm_node_passes_model_profile():
    settings = Settings()
    sink = FakeSink()
    client = FakeClient([StreamChunk(delta="你好", finish_reason="stop")])
    state = initial_state(_request(), route="fast", reason="manual", confidence=1.0)
    state["messages"] = [{"role": "user", "content": "你好"}]
    ctx = RuntimeContext(
        sink=sink,  # type: ignore[arg-type]
        client=client,  # type: ignore[arg-type]
        settings=settings,
        model="deepseek-reasoner",
        deadline_at_ms=int(time.time() * 1000) + 60_000,
        max_tokens=2048,
        temperature=0.1,
        supports_temperature=False,
    )

    await fast_llm_node(state, ctx)

    assert client.kwargs == {
        "model": "deepseek-reasoner",
        "max_tokens": 2048,
        "temperature": 0.1,
        "supports_temperature": False,
        "tools": None,
    }


@pytest.mark.asyncio
async def test_deepseek_client_maps_auth_error():
    transport = httpx.MockTransport(
        lambda request: httpx.Response(401, json={"error": {"message": "invalid key"}})
    )
    settings = Settings()
    settings.llm.api_key = "bad-key"
    settings.llm.max_retries = 0
    client = DeepSeekClient(settings, transport=transport)

    with pytest.raises(LLMError) as excinfo:
        [chunk async for chunk in client.stream_chat([{"role": "user", "content": "hi"}])]

    assert excinfo.value.code == 90001
    assert excinfo.value.retryable is False
    assert excinfo.value.status == 401


@pytest.mark.asyncio
async def test_fast_llm_node_streams_tokens_in_512_chunks():
    settings = Settings()
    sink = FakeSink()
    long_text = "中" * 600
    client = FakeClient(
        [
            StreamChunk(delta=long_text),
            StreamChunk(delta="完", finish_reason="stop", input_tokens=9, output_tokens=4),
        ]
    )
    state = initial_state(
        _request(),
        route="fast",
        reason="manual",
        confidence=1.0,
    )
    state["messages"] = [
        {"role": "system", "content": "sys"},
        {"role": "user", "content": "问题"},
    ]
    ctx = RuntimeContext(
        sink=sink,  # type: ignore[arg-type]
        client=client,  # type: ignore[arg-type]
        settings=settings,
        model="deepseek-chat",
        deadline_at_ms=int(time.time() * 1000) + 60_000,
    )

    result = await fast_llm_node(state, ctx)

    token_events = [payload["delta"] for event_type, payload in sink.events if event_type == "token"]
    assert "".join(token_events) == long_text + "完"
    assert [len(piece) for piece in token_events] == [512, 88, 1]
    assert result["answer"] == long_text + "完"
    assert result["finish_reason"] == "stop"
    assert result["usage"] == {"inputTokens": 9, "outputTokens": 4, "cost": 0}


@pytest.mark.asyncio
async def test_fast_llm_node_estimates_usage_when_missing():
    settings = Settings()
    sink = FakeSink()
    client = FakeClient([StreamChunk(delta="你好", finish_reason="stop")])
    state = initial_state(_request(), route="fast", reason="manual", confidence=1.0)
    state["messages"] = [{"role": "user", "content": "你好"}]
    ctx = RuntimeContext(
        sink=sink,  # type: ignore[arg-type]
        client=client,  # type: ignore[arg-type]
        settings=settings,
        model="deepseek-chat",
        deadline_at_ms=int(time.time() * 1000) + 60_000,
    )

    result = await fast_llm_node(state, ctx)

    assert result["usage"]["inputTokens"] > 0
    assert result["usage"]["outputTokens"] == 2


def test_fast_path_uses_llm_when_client_available(client, chat_payload, auth_headers, monkeypatch):
    class StubDeepSeekClient:
        def __init__(self, settings) -> None:
            self.available = True

        async def stream_chat(self, messages, *, model=None, **kwargs):
            yield StreamChunk(delta="你好")
            yield StreamChunk(delta="，世界", finish_reason="stop", input_tokens=5, output_tokens=3)

    monkeypatch.setattr(engine_module, "DeepSeekClient", StubDeepSeekClient)
    payload = {**chat_payload, "deadlineAt": int(time.time() * 1000) + 60_000}

    with client.stream(
        "POST",
        "/internal/v1/chat/stream",
        json=payload,
        headers={**auth_headers, "Accept": "text/event-stream"},
    ) as response:
        assert response.status_code == 200
        events = parse_sse("".join(response.iter_text()))

    types = [event["event"] for event in events]
    assert types == ["start", "route", "token", "token", "usage", "done"]
    assert "".join(event["data"]["delta"] for event in events if event["event"] == "token") == "你好，世界"
    assert events[-2]["data"] == {"inputTokens": 5, "outputTokens": 3, "cost": 0}
    assert events[-1]["data"]["finishReason"] == "stop"


def _request():
    from agenthub_ai.api.schemas import ChatStreamRequest

    return ChatStreamRequest(
        requestId="req-1",
        userId="user-1",
        conversationId="conv-1",
        userMessageId="msg-user-1",
        assistantMessageId="msg-assistant-1",
        content="你好",
        mode="auto",
        deadlineAt=int(time.time() * 1000) + 60_000,
    )
