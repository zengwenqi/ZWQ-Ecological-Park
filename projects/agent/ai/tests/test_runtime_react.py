"""ReAct 深度化：观察再规划、循环检测、失败熔断与开关等价性（docs/04 §3.14）。"""

from __future__ import annotations

import json
import time

import pytest

from agenthub_ai.api.schemas import ChatStreamRequest
from agenthub_ai.llm.deepseek import StreamChunk
from agenthub_ai.mcp.errors import TOOL_CALL_LIMIT, TOOL_TIMEOUT, McpError
from agenthub_ai.mcp.models import ServerSpec, ToolSpec
from agenthub_ai.runtime import nodes as nodes_module
from agenthub_ai.runtime.engine import _attach_tools
from agenthub_ai.runtime.graph import run_deep_graph
from agenthub_ai.runtime.nodes import RuntimeContext
from agenthub_ai.runtime.state import initial_state
from agenthub_ai.settings import Settings


def _tool_chunk(call_id: str = "call-1", city: str = "北京") -> StreamChunk:
    return StreamChunk(
        finish_reason="tool_calls",
        tool_calls=[
            {
                "index": 0,
                "id": call_id,
                "function": {"name": "weather_now", "arguments": json.dumps({"city": city}, ensure_ascii=False)},
            }
        ],
    )


def _answer_chunk(text: str = "综合回答。") -> StreamChunk:
    return StreamChunk(delta=text, finish_reason="stop", input_tokens=20, output_tokens=6)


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
    def __init__(self) -> None:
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
        return self.server, self.tool

    async def tool_aliases(self, allowed):
        return {self.tool.model_name: self.tool.public_name}


class FakeMcpClient:
    """按 fail_times 在前 N 次调用抛错，用于验证重试与失败熔断。"""

    def __init__(self, fail_times: int = 0) -> None:
        self.fail_times = fail_times
        self.calls: list[dict] = []

    async def call_tool(self, server, tool_name, arguments, *, timeout_ms=None):
        self.calls.append({"server": server.id, "tool": tool_name, "arguments": arguments})
        if len(self.calls) <= self.fail_times:
            raise McpError(TOOL_TIMEOUT, "工具调用超时")
        return {"content": [{"type": "text", "text": f"{arguments.get('city', '')}晴 25 度"}]}


def _request(max_tool_calls: int = 5) -> ChatStreamRequest:
    return ChatStreamRequest(
        requestId="req-react-m33",
        userId="user-1",
        conversationId="conv-1",
        userMessageId="msg-user-1",
        assistantMessageId="msg-assistant-1",
        content="北京和上海今天天气怎么样",
        mode="deep",
        kbIds=[],
        allowedTools=["weather.now"],
        budget={"contextTokens": 8000, "historyTurns": 6, "maxToolCalls": max_tool_calls},
        deadlineAt=int(time.time() * 1000) + 60_000,
    )


def _context(
    sink: FakeSink,
    script: list[list[StreamChunk]],
    *,
    enabled: bool = True,
    max_duplicate_calls: int = 1,
    max_consecutive_failures: int = 2,
    retry_failed_tools: int = 1,
    registry: FakeRegistry | None = None,
    max_tool_calls: int = 5,
    max_steps: int = 8,
) -> RuntimeContext:
    registry = registry or FakeRegistry()
    settings = Settings()
    settings.react.enabled = enabled
    settings.react.max_duplicate_calls = max_duplicate_calls
    settings.react.max_consecutive_failures = max_consecutive_failures
    settings.react.retry_failed_tools = retry_failed_tools
    return RuntimeContext(
        sink=sink,  # type: ignore[arg-type]
        client=ScriptedClient(script),  # type: ignore[arg-type]
        settings=settings,
        model="deepseek-chat",
        deadline_at_ms=int(time.time() * 1000) + 60_000,
        tool_registry=registry,  # type: ignore[arg-type]
        tool_definitions=[registry.tool.to_openai()],
        tool_name_map={registry.tool.model_name: registry.tool.public_name},
        allowed_tools={"weather.now"},
        max_tool_calls=max_tool_calls,
        max_steps=max_steps,
    )


def _state():
    return initial_state(_request(), route="deep", reason="manual", confidence=1.0)


def _system_messages(messages: list[dict]) -> list[str]:
    return [str(item.get("content") or "") for item in messages if item.get("role") == "system"]


@pytest.mark.asyncio
async def test_disabled_keeps_plain_tool_loop(monkeypatch):
    mcp_client = FakeMcpClient()
    monkeypatch.setattr(nodes_module, "get_mcp_client", lambda _cfg: mcp_client)
    sink = FakeSink()
    ctx = _context(sink, [[_tool_chunk()], [_answer_chunk()]], enabled=False)

    result = await run_deep_graph(_state(), ctx)

    assert result["answer"] == "综合回答。"
    assert result["finish_reason"] == "stop"
    assert len(sink.of("tool_call")) == 1
    assert len(mcp_client.calls) == 1
    # 关闭时不注入观察摘要，第二轮回填消息中只有首轮系统提示
    second_messages = ctx.client.calls[1]["messages"]  # type: ignore[attr-defined]
    assert len(_system_messages(second_messages)) == 1
    assert "观察摘要" not in _system_messages(second_messages)[0]
    assert ctx.react_stats == {}
    assert ctx.react_disabled is False


@pytest.mark.asyncio
async def test_observation_digest_drives_second_tool_round(monkeypatch):
    mcp_client = FakeMcpClient()
    monkeypatch.setattr(nodes_module, "get_mcp_client", lambda _cfg: mcp_client)
    sink = FakeSink()
    ctx = _context(
        sink,
        [[_tool_chunk("call-1", "北京")], [_tool_chunk("call-2", "上海")], [_answer_chunk()]],
    )

    result = await run_deep_graph(_state(), ctx)

    assert len(sink.of("tool_call")) == 2
    assert len(sink.of("tool_result")) == 2
    assert all(item["status"] == "success" for item in sink.of("tool_result"))
    assert len(mcp_client.calls) == 2
    # 每轮工具执行后都注入观察摘要，驱动模型再规划
    second_messages = ctx.client.calls[1]["messages"]  # type: ignore[attr-defined]
    assert any("观察摘要" in text for text in _system_messages(second_messages))
    assert any("北京晴" in text for text in _system_messages(second_messages))
    third_messages = ctx.client.calls[2]["messages"]  # type: ignore[attr-defined]
    assert sum("观察摘要" in text for text in _system_messages(third_messages)) == 2
    assert third_messages[-1]["role"] == "system"
    assert result["answer"] == "综合回答。"
    assert result["finish_reason"] == "stop"


@pytest.mark.asyncio
async def test_duplicate_call_skipped_and_tools_disabled(monkeypatch):
    mcp_client = FakeMcpClient()
    monkeypatch.setattr(nodes_module, "get_mcp_client", lambda _cfg: mcp_client)
    sink = FakeSink()
    ctx = _context(
        sink,
        [[_tool_chunk("call-1", "北京")], [_tool_chunk("call-2", "北京")], [_answer_chunk()]],
        max_duplicate_calls=0,
    )

    result = await run_deep_graph(_state(), ctx)

    # 第二次相同工具+参数不再触达 MCP，但仍保持 tool_call/tool_result 事件成对
    assert len(mcp_client.calls) == 1
    assert len(sink.of("tool_call")) == 2
    results = sink.of("tool_result")
    assert results[0]["status"] == "success"
    assert results[1]["status"] == "failed"
    assert results[1]["errorCode"] == TOOL_CALL_LIMIT
    assert ctx.react_disabled is True
    assert ctx.react_stats["duplicateSkipped"] == 1
    third_messages = ctx.client.calls[2]["messages"]  # type: ignore[attr-defined]
    assert "重复" in _system_messages(third_messages)[-1]
    # 检测到循环后不再向模型提供工具，直接收尾
    assert ctx.client.calls[2]["tools"] is None  # type: ignore[attr-defined]
    assert result["finish_reason"] == "stop"
    assert result["answer"] == "综合回答。"


@pytest.mark.asyncio
async def test_consecutive_failures_disable_tools(monkeypatch):
    mcp_client = FakeMcpClient(fail_times=10)
    monkeypatch.setattr(nodes_module, "get_mcp_client", lambda _cfg: mcp_client)
    sink = FakeSink()
    ctx = _context(
        sink,
        [
            [_tool_chunk("call-1", "北京")],
            [_tool_chunk("call-2", "上海")],
            [_answer_chunk("当前无法获取实时天气。")],
        ],
        max_consecutive_failures=2,
        retry_failed_tools=0,
    )

    result = await run_deep_graph(_state(), ctx)

    assert [item["status"] for item in sink.of("tool_result")] == ["timeout", "timeout"]
    assert ctx.react_disabled is True
    assert ctx.react_stats["failureStops"] == 1
    third_messages = ctx.client.calls[2]["messages"]  # type: ignore[attr-defined]
    assert "连续失败" in _system_messages(third_messages)[-1]
    assert ctx.client.calls[2]["tools"] is None  # type: ignore[attr-defined]
    assert result["answer"] == "当前无法获取实时天气。"
    assert result["finish_reason"] == "stop"


@pytest.mark.asyncio
async def test_failed_tool_retried_once_without_extra_events(monkeypatch):
    mcp_client = FakeMcpClient(fail_times=1)
    monkeypatch.setattr(nodes_module, "get_mcp_client", lambda _cfg: mcp_client)
    sink = FakeSink()
    ctx = _context(
        sink,
        [[_tool_chunk()], [_answer_chunk()]],
        retry_failed_tools=1,
    )

    result = await run_deep_graph(_state(), ctx)

    assert len(mcp_client.calls) == 2
    assert len(sink.of("tool_call")) == 1
    assert len(sink.of("tool_result")) == 1
    assert sink.of("tool_result")[0]["status"] == "success"
    assert ctx.react_stats["retries"] == 1
    assert result["tool_results"][0]["attempts"] == 2
    assert result["finish_reason"] == "stop"


@pytest.mark.asyncio
async def test_react_override_step_budget_only_when_enabled(monkeypatch):
    class Registry:
        async def tool_definitions(self, allowed):
            return []

        async def tool_aliases(self, allowed):
            return {}

    monkeypatch.setattr("agenthub_ai.mcp.registry.get_registry", lambda: Registry())
    enabled = Settings()
    enabled.react.enabled = True
    enabled.react.max_steps = 9
    ctx = RuntimeContext(
        sink=FakeSink(),  # type: ignore[arg-type]
        client=object(),  # type: ignore[arg-type]
        settings=enabled,
        model="deepseek-chat",
        deadline_at_ms=0,
    )

    await _attach_tools(ctx, _request())

    assert ctx.max_steps == 9

    disabled = RuntimeContext(
        sink=FakeSink(),  # type: ignore[arg-type]
        client=object(),  # type: ignore[arg-type]
        settings=Settings(),
        model="deepseek-chat",
        deadline_at_ms=0,
    )
    await _attach_tools(disabled, _request())
    assert disabled.max_steps == Settings().mcp.max_steps
