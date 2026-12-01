"""MCP JSON-RPC 客户端：初始化、工具列表/调用、SSE 响应与异常映射（docs/04 §9.4）。"""

from __future__ import annotations

import json

import httpx
import pytest

from agenthub_ai.mcp.client import McpClient
from agenthub_ai.mcp.errors import McpError
from agenthub_ai.mcp.models import ServerSpec
from agenthub_ai.settings import MCPSettings


def _server(**overrides) -> ServerSpec:
    base = {
        "id": "srv-1",
        "name": "天气服务",
        "slug": "weather",
        "transport": "http",
        "url": "https://mcp.example.com/rpc",
        "timeout_ms": 2000,
    }
    base.update(overrides)
    return ServerSpec(**base)


def _rpc(method: str, result=None, *, status: int = 200, headers=None, content_type="application/json"):
    body = {"jsonrpc": "2.0", "id": 1, "result": result if result is not None else {}}
    return httpx.Response(
        status,
        content=json.dumps(body).encode("utf-8"),
        headers={"content-type": content_type, **(headers or {})},
    )


@pytest.mark.asyncio
async def test_http_list_tools_initializes_and_reuses_session():
    seen: list[tuple[str, str]] = []

    def handler(request: httpx.Request) -> httpx.Response:
        payload = json.loads(request.content)
        seen.append((payload["method"], request.headers.get("mcp-session-id", "")))
        if payload["method"] == "initialize":
            return _rpc("initialize", {"protocolVersion": "2024-11-05"}, headers={"Mcp-Session-Id": "sess-1"})
        if payload["method"] == "notifications/initialized":
            return httpx.Response(202)
        return _rpc("tools/list", {"tools": [{"name": "now", "description": "查询", "inputSchema": {}}]})

    client = McpClient(MCPSettings(), transport=httpx.MockTransport(handler))

    tools = await client.list_tools(_server())

    assert tools == [{"name": "now", "description": "查询", "inputSchema": {}}]
    assert [method for method, _ in seen] == ["initialize", "notifications/initialized", "tools/list"]
    assert seen[-1][1] == "sess-1"


@pytest.mark.asyncio
async def test_http_call_tool_returns_result():
    def handler(request: httpx.Request) -> httpx.Response:
        payload = json.loads(request.content)
        if payload["method"] == "initialize":
            return _rpc("initialize", {})
        if payload["method"] == "notifications/initialized":
            return httpx.Response(202)
        assert payload["params"] == {"name": "now", "arguments": {"city": "北京"}}
        return _rpc("tools/call", {"content": [{"type": "text", "text": "晴"}]})

    client = McpClient(MCPSettings(), transport=httpx.MockTransport(handler))

    result = await client.call_tool(_server(), "now", {"city": "北京"})

    assert result["content"][0]["text"] == "晴"


@pytest.mark.asyncio
async def test_http_call_tool_maps_is_error_to_40008():
    def handler(request: httpx.Request) -> httpx.Response:
        payload = json.loads(request.content)
        if payload["method"] == "initialize":
            return _rpc("initialize", {})
        if payload["method"] == "notifications/initialized":
            return httpx.Response(202)
        return _rpc("tools/call", {"isError": True, "content": [{"type": "text", "text": "参数错误"}]})

    client = McpClient(MCPSettings(), transport=httpx.MockTransport(handler))

    with pytest.raises(McpError) as exc:
        await client.call_tool(_server(), "now", {})

    assert exc.value.code == 40008
    assert "参数错误" in exc.value.message


@pytest.mark.asyncio
async def test_http_timeout_maps_to_40001():
    def handler(request: httpx.Request) -> httpx.Response:
        raise httpx.ReadTimeout("timeout", request=request)

    client = McpClient(MCPSettings(), transport=httpx.MockTransport(handler))

    with pytest.raises(McpError) as exc:
        await client.list_tools(_server(), timeout_s=0.5)

    assert exc.value.code == 40001


@pytest.mark.asyncio
async def test_http_status_error_maps_to_40005():
    def handler(request: httpx.Request) -> httpx.Response:
        return httpx.Response(500, content=b"boom")

    client = McpClient(MCPSettings(), transport=httpx.MockTransport(handler))

    with pytest.raises(McpError) as exc:
        await client.list_tools(_server())

    assert exc.value.code == 40005


@pytest.mark.asyncio
async def test_http_parses_sse_response():
    def handler(request: httpx.Request) -> httpx.Response:
        payload = json.loads(request.content)
        if payload["method"] == "initialize":
            return _rpc("initialize", {})
        if payload["method"] == "notifications/initialized":
            return httpx.Response(202)
        frame = (
            "event: message\n"
            'data: {"jsonrpc":"2.0","id":1,"result":{"tools":[{"name":"now"}]}}\n\n'
        )
        return httpx.Response(200, content=frame.encode("utf-8"), headers={"content-type": "text/event-stream"})

    client = McpClient(MCPSettings(), transport=httpx.MockTransport(handler))

    tools = await client.list_tools(_server())

    assert tools == [{"name": "now"}]
