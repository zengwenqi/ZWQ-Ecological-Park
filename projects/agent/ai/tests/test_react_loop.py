"""深度路径 ReAct 工具循环：事件顺序、预算、步数与失败降级（docs/04 §3.5）。"""

from __future__ import annotations

import json
import time

import pytest

from agenthub_ai.api.schemas import ChatStreamRequest
from agenthub_ai.llm.deepseek import StreamChunk
from agenthub_ai.mcp.errors import McpError
from agenthub_ai.mcp.models import ServerSpec, ToolSpec
from agenthub_ai.runtime import nodes as nodes_module
from agenthub_ai.runtime.engine import _attach_tools
from agenthub_ai.runtime.graph import run_deep_graph
from agenthub_ai.runtime.nodes import RuntimeContext
from agenthub_ai.runtime.state import initial_state
from agenthub_ai.settings import MCPSettings, Settings

TOOL_CALL_CHUNK = StreamChunk(
    finish_reason="tool_calls",
    tool_calls=[
        {
            "index": 0,
            "id": "call-1",
            "function": {"name": "weather_now", "arguments": '{"city":"北京"}'},
        }
    ],
)


class FakeSink:
    def __init__(self) -> None:
        self.events: list[tuple[str, dict]] = []

    async def emit(self, event_type: str, payload: dict) -> None:
        self.events.append((event_type, payload))

    def of(self, event_type: str) -> list[dict]:
        return [payload for name, payload in self.events if name == event_type]


class ScriptedClient:
    def __init__(self, script: list[list[StreamChunk]]) -> None:
        self.script = list(script)
        self.calls: list[dict] = []

    async def stream_chat(self, messages, *, model=None, tools=None, tool_choice=None, **kwargs):
        self.calls.append({"messages": [dict(item) for item in messages], "tools": tools})
        for chunk in self.script.pop(0):
            yield chunk


class FakeRegistry:
    def __init__(self, *, error: McpError | None = None) -> None:
        self.error = error
        self.server = ServerSpec(
            id="srv-1",
            name="天气服务",
            slug="weather",
            transport="http",
            url="http://127.0.0.1:9006/mcp",
            timeout_ms=2000,
        )
        self.tool = ToolSpec(
            server_id="srv-1",
            server_slug="weather",
            name="now",
            description="查询实时天气",
            input_schema={
                "type": "object",
                "properties": {"city": {"type": "string"}},
                "required": ["city"],
            },
        )

    async def resolve(self, tool_name, *, allowed=None, enabled_only=True):
        if self.error is not None:
            raise self.error
        return self.server, self.tool

    async def tool_aliases(self, allowed):
        return {self.tool.model_name: self.tool.public_name}


class FakeMcpClient:
    def __init__(self) -> None:
        self.calls: list[dict] = []

    async def call_tool(self, server, tool_name, arguments, *, timeout_ms=None):
        self.calls.append({"server": server.id, "tool": tool_name, "arguments": arguments})
        return {"content": [{"type": "text", "text": "北京晴 25 度"}]}


def _request(allowed_tools: list[str], *, max_tool_calls: int = 5):
    return ChatStreamRequest(
        requestId="req-react-1",
        userId="user-1",
        conversationId="conv-1",
        userMessageId="msg-user-1",
        assistantMessageId="msg-assistant-1",
        content="北京今天天气怎么样",
        mode="deep",
        kbIds=[],
        allowedTools=allowed_tools,
        budget={"contextTokens": 8000, "historyTurns": 6, "maxToolCalls": max_tool_calls},
        deadlineAt=int(time.time() * 1000) + 60_000,
    )


def _context(
    sink: FakeSink,
    script: list[list[StreamChunk]],
    *,
    registry: FakeRegistry | None = None,
    allowed: set[str] | None = None,
    max_tool_calls: int = 5,
    max_steps: int = 6,
) -> RuntimeContext:
    registry = registry or FakeRegistry()
    return RuntimeContext(
        sink=sink,  # type: ignore[arg-type]
        client=ScriptedClient(script),  # type: ignore[arg-type]
        settings=Settings(),
        model="deepseek-chat",
        deadline_at_ms=int(time.time() * 1000) + 60_000,
        tool_registry=registry,  # type: ignore[arg-type]
        tool_definitions=[registry.tool.to_openai()],
        tool_name_map={registry.tool.model_name: registry.tool.public_name},
        allowed_tools=allowed if allowed is not None else {"weather.now"},
        max_tool_calls=max_tool_calls,
        max_steps=max_steps,
    )


@pytest.mark.asyncio
async def test_tool_loop_emits_events_and_feeds_result_back(monkeypatch):
    mcp_client = FakeMcpClient()
    monkeypatch.setattr(nodes_module, "get_mcp_client", lambda _cfg: mcp_client)
    sink = FakeSink()
    ctx = _context(
        sink,
        [
            [TOOL_CALL_CHUNK],
            [StreamChunk(delta="北京今天晴，25 度。", finish_reason="stop", input_tokens=30, output_tokens=8)],
        ],
    )

    result = await run_deep_graph(initial_state(_request(["weather.now"]), route="deep",
                                                reason="manual", confidence=1.0), ctx)

    types = [event_type for event_type, _ in sink.events]
    assert types.index("tool_call") < types.index("tool_result") < types.index("token")

    call_event = sink.of("tool_call")[0]
    assert call_event["callId"] == "call-1"
    assert call_event["tool"] == "weather.now"
    assert call_event["server"] == "srv-1"
    assert call_event["arguments"] == {"city": "北京"}

    result_event = sink.of("tool_result")[0]
    assert result_event["status"] == "success"
    assert result_event["errorCode"] is None
    assert result_event["truncated"] is False
    assert "北京晴" in result_event["summary"]

    assert result["answer"] == "北京今天晴，25 度。"
    assert result["finish_reason"] == "stop"
    assert result["tool_steps"] == 1
    assert result["usage"]["outputTokens"] == 8
    assert mcp_client.calls == [{"server": "srv-1", "tool": "now", "arguments": {"city": "北京"}}]

    second_messages = ctx.client.calls[1]["messages"]  # type: ignore[attr-defined]
    assistant_call = next(item for item in second_messages if item.get("role") == "assistant")
    assert assistant_call["tool_calls"][0]["function"]["name"] == "weather_now"
    tool_message = next(item for item in second_messages if item.get("role") == "tool")
    assert tool_message["tool_call_id"] == "call-1"
    assert json.loads(tool_message["content"])["data"]["content"][0]["text"] == "北京晴 25 度"
    assert ctx.client.calls[1]["tools"]  # type: ignore[attr-defined]


@pytest.mark.asyncio
async def test_tool_budget_stops_further_calls(monkeypatch):
    mcp_client = FakeMcpClient()
    monkeypatch.setattr(nodes_module, "get_mcp_client", lambda _cfg: mcp_client)
    sink = FakeSink()
    ctx = _context(
        sink,
        [[TOOL_CALL_CHUNK], [TOOL_CALL_CHUNK]],
        max_tool_calls=1,
    )

    result = await run_deep_graph(initial_state(_request(["weather.now"]), route="deep",
                                                reason="manual", confidence=1.0), ctx)

    assert len(sink.of("tool_call")) == 1
    assert len(sink.of("tool_result")) == 1
    assert result["tool_steps"] == 1
    assert result["tool_budget_exhausted"] is True
    assert result["finish_reason"] == "tool_limit"
    assert ctx.client.calls[1]["tools"] is None  # type: ignore[attr-defined]


@pytest.mark.asyncio
async def test_step_limit_terminates_loop(monkeypatch):
    monkeypatch.setattr(nodes_module, "get_mcp_client", lambda _cfg: FakeMcpClient())
    sink = FakeSink()
    ctx = _context(sink, [[TOOL_CALL_CHUNK]], max_steps=1)

    result = await run_deep_graph(initial_state(_request(["weather.now"]), route="deep",
                                                reason="manual", confidence=1.0), ctx)

    assert len(sink.of("tool_call")) == 1
    assert result["finish_reason"] == "step_limit"
    assert result["steps"] == 2


@pytest.mark.asyncio
async def test_unauthorized_tool_fails_without_calling_server(monkeypatch):
    mcp_client = FakeMcpClient()
    monkeypatch.setattr(nodes_module, "get_mcp_client", lambda _cfg: mcp_client)
    sink = FakeSink()
    ctx = _context(
        sink,
        [[TOOL_CALL_CHUNK], [StreamChunk(delta="无法调用该工具。", finish_reason="stop")]],
        allowed={"weather.other"},
    )

    result = await run_deep_graph(initial_state(_request(["weather.now"]), route="deep",
                                                reason="manual", confidence=1.0), ctx)

    result_event = sink.of("tool_result")[0]
    assert result_event["status"] == "failed"
    assert result_event["errorCode"] == 40002
    assert mcp_client.calls == []
    assert result["answer"] == "无法调用该工具。"


@pytest.mark.asyncio
async def test_schema_violation_returns_40004(monkeypatch):
    mcp_client = FakeMcpClient()
    monkeypatch.setattr(nodes_module, "get_mcp_client", lambda _cfg: mcp_client)
    bad_call = StreamChunk(
        finish_reason="tool_calls",
        tool_calls=[{"index": 0, "id": "call-2", "function": {"name": "weather_now", "arguments": "{}"}}],
    )
    sink = FakeSink()
    ctx = _context(sink, [[bad_call], [StreamChunk(delta="缺少城市。", finish_reason="stop")]])

    result = await run_deep_graph(initial_state(_request(["weather.now"]), route="deep",
                                                reason="manual", confidence=1.0), ctx)

    result_event = sink.of("tool_result")[0]
    assert result_event["status"] == "failed"
    assert result_event["errorCode"] == 40004
    assert mcp_client.calls == []
    assert result["answer"] == "缺少城市。"


@pytest.mark.asyncio
async def test_unknown_tool_reports_40006(monkeypatch):
    sink = FakeSink()
    registry = FakeRegistry(error=McpError(40006, "工具不存在: weather.now"))
    ctx = _context(
        sink,
        [[TOOL_CALL_CHUNK], [StreamChunk(delta="工具不可用。", finish_reason="stop")]],
        registry=registry,
    )

    await run_deep_graph(initial_state(_request(["weather.now"]), route="deep",
                                       reason="manual", confidence=1.0), ctx)

    call_event = sink.of("tool_call")[0]
    assert call_event["server"] == ""
    result_event = sink.of("tool_result")[0]
    assert result_event["status"] == "failed"
    assert result_event["errorCode"] == 40006


@pytest.mark.asyncio
async def test_attach_tools_wires_definitions_and_budget(monkeypatch):
    definitions = [FakeRegistry().tool.to_openai()]
    seen: list[list[str]] = []

    class Registry:
        async def tool_definitions(self, allowed):
            seen.append(list(allowed))
            return definitions

        async def tool_aliases(self, allowed):
            return {"weather_now": "weather.now"}

    monkeypatch.setattr("agenthub_ai.mcp.registry.get_registry", lambda: Registry())
    ctx = RuntimeContext(
        sink=FakeSink(),  # type: ignore[arg-type]
        client=object(),  # type: ignore[arg-type]
        settings=Settings(),
        model="deepseek-chat",
        deadline_at_ms=0,
    )

    await _attach_tools(ctx, _request(["Weather.Now"], max_tool_calls=3))

    assert seen == [["weather.now"]]
    assert ctx.allowed_tools == {"weather.now"}
    assert ctx.max_tool_calls == 3
    assert ctx.max_steps == Settings().mcp.max_steps
    assert ctx.tool_definitions == definitions
    assert ctx.tool_name_map == {"weather_now": "weather.now"}


@pytest.mark.asyncio
async def test_attach_tools_skips_when_budget_zero_or_disabled(monkeypatch):
    class Registry:
        async def tool_definitions(self, allowed):
            raise AssertionError("不应加载工具定义")

    monkeypatch.setattr("agenthub_ai.mcp.registry.get_registry", lambda: Registry())
    ctx = RuntimeContext(
        sink=FakeSink(),  # type: ignore[arg-type]
        client=object(),  # type: ignore[arg-type]
        settings=Settings(),
        model="deepseek-chat",
        deadline_at_ms=0,
    )
    await _attach_tools(ctx, _request(["weather.now"], max_tool_calls=0))

    assert ctx.tool_definitions is None
    assert ctx.allowed_tools is None

    disabled = RuntimeContext(
        sink=FakeSink(),  # type: ignore[arg-type]
        client=object(),  # type: ignore[arg-type]
        settings=Settings(mcp=MCPSettings(enabled=False)),
        model="deepseek-chat",
        deadline_at_ms=0,
    )
    await _attach_tools(disabled, _request(["weather.now"]))

    assert disabled.tool_definitions is None
    assert disabled.allowed_tools is None
