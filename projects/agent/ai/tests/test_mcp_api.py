"""I-12/I-13/I-14 MCP 内部接口：鉴权、同步与工具执行（docs/05 §13.6）。"""

from __future__ import annotations

import pytest

from agenthub_ai.mcp.errors import McpError
from agenthub_ai.mcp.models import ServerSpec, ToolSpec

SERVERS_URL = "/internal/v1/mcp/servers"
SYNC_URL = "/internal/v1/mcp/servers/srv-1/sync"
TOOL_CALL_URL = "/internal/v1/mcp/tools/call"


def _tool() -> ToolSpec:
    return ToolSpec(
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


def _server() -> ServerSpec:
    return ServerSpec(
        id="srv-1",
        name="天气服务",
        slug="weather",
        transport="http",
        url="http://127.0.0.1:9006/mcp",
        headers={"X-Env": "prod"},
        env={"API_KEY": "secret"},
        timeout_ms=3000,
        health_status="healthy",
        tools=[_tool()],
    )


class FakeRegistry:
    def __init__(self, *, servers=None, sync_result=None, server_error=None):
        self._servers = servers if servers is not None else [_server()]
        self._sync_result = sync_result
        self._server_error = server_error
        self.invalidated = False

    def invalidate(self) -> None:
        self.invalidated = True

    async def servers(self, *, enabled_only: bool = True, refresh: bool = False):
        return list(self._servers)

    async def get_server(self, server_id: str, *, include_disabled: bool = False):
        if self._server_error is not None:
            raise self._server_error
        for server in self._servers:
            if server.id == server_id:
                return server
        raise McpError(40005, "MCP 服务不存在或未启用")

    async def sync(self, server_id: str):
        return self._sync_result


class FakeMcpClient:
    def __init__(self, *, result=None, error=None):
        self.result = result
        self.error = error
        self.calls: list[dict] = []

    async def call_tool(self, server, tool_name, arguments, *, timeout_ms=None):
        self.calls.append(
            {"server": server.id, "tool": tool_name, "arguments": arguments, "timeoutMs": timeout_ms}
        )
        if self.error is not None:
            raise self.error
        return self.result


def _patch(monkeypatch, registry, mcp_client=None) -> None:
    monkeypatch.setattr("agenthub_ai.api.mcp.get_registry", lambda: registry)
    if mcp_client is not None:
        monkeypatch.setattr("agenthub_ai.api.mcp.get_mcp_client", lambda _cfg: mcp_client)


def test_mcp_endpoints_require_internal_token(client):
    response = client.get(SERVERS_URL)

    assert response.status_code == 503
    assert response.json()["code"] == 90008


def test_list_servers_returns_tools_and_secrets(client, auth_headers, monkeypatch):
    _patch(monkeypatch, FakeRegistry())

    body = client.get(SERVERS_URL, params={"enabledOnly": "true"}, headers=auth_headers).json()

    assert body["code"] == 0
    item = body["data"]["items"][0]
    assert item["id"] == "srv-1"
    assert item["slug"] == "weather"
    assert item["headers"] == {"X-Env": "prod"}
    assert item["env"] == {"API_KEY": "secret"}
    assert item["tools"][0]["name"] == "now"
    assert item["tools"][0]["inputSchema"]["required"] == ["city"]


def test_sync_server_returns_tools(client, auth_headers, monkeypatch):
    result = {
        "serverId": "srv-1",
        "healthStatus": "healthy",
        "tools": [{"name": "now", "description": "查询实时天气", "inputSchema": {}}],
        "syncedAt": 1761700000000,
        "durationMs": 12,
        "errorCode": None,
    }
    registry = FakeRegistry(sync_result=result)
    _patch(monkeypatch, registry)

    body = client.post(SYNC_URL, headers=auth_headers, json={"traceId": "trace-1"}).json()

    assert body["code"] == 0
    assert body["data"]["healthStatus"] == "healthy"
    assert body["data"]["tools"][0]["name"] == "now"
    assert registry.invalidated is True


def test_sync_unhealthy_server_returns_error_code_with_data(client, auth_headers, monkeypatch):
    result = {
        "serverId": "srv-1",
        "healthStatus": "unhealthy",
        "tools": [],
        "syncedAt": 1761700000000,
        "durationMs": 3000,
        "errorCode": 40005,
    }
    _patch(monkeypatch, FakeRegistry(sync_result=result))

    body = client.post(SYNC_URL, headers=auth_headers, json={}).json()

    assert body["code"] == 40005
    assert body["data"]["healthStatus"] == "unhealthy"


def test_call_tool_success_returns_truncated_result(client, auth_headers, monkeypatch):
    mcp_client = FakeMcpClient(result={"content": [{"type": "text", "text": "北京晴 25 度"}]})
    registry = FakeRegistry()
    _patch(monkeypatch, registry, mcp_client)

    body = client.post(
        TOOL_CALL_URL,
        headers=auth_headers,
        json={
            "userId": "user-1",
            "serverId": "srv-1",
            "toolName": "now",
            "callId": "call-1",
            "arguments": {"city": "北京"},
        },
    ).json()

    assert body["code"] == 0
    data = body["data"]
    assert data["status"] == "success"
    assert data["truncated"] is False
    assert data["errorCode"] is None
    assert "北京晴" in data["resultDigest"]
    assert registry.invalidated is True
    assert mcp_client.calls == [
        {"server": "srv-1", "tool": "now", "arguments": {"city": "北京"}, "timeoutMs": 3000}
    ]


def test_call_tool_timeout_returns_status_and_error_code(client, auth_headers, monkeypatch):
    mcp_client = FakeMcpClient(error=McpError(40001, "工具调用超时"))
    _patch(monkeypatch, FakeRegistry(), mcp_client)

    body = client.post(
        TOOL_CALL_URL,
        headers=auth_headers,
        json={
            "userId": "user-1",
            "serverId": "srv-1",
            "toolName": "now",
            "callId": "call-2",
            "arguments": {"city": "北京"},
        },
    ).json()

    assert body["code"] == 0
    assert body["data"]["status"] == "timeout"
    assert body["data"]["errorCode"] == 40001
    assert body["data"]["result"] is None


def test_call_tool_rejects_unknown_tool_and_invalid_arguments(client, auth_headers, monkeypatch):
    _patch(monkeypatch, FakeRegistry(), FakeMcpClient(result={}))

    missing = client.post(
        TOOL_CALL_URL,
        headers=auth_headers,
        json={
            "userId": "user-1",
            "serverId": "srv-1",
            "toolName": "absent",
            "callId": "call-3",
            "arguments": {},
        },
    ).json()
    assert missing["code"] == 40006

    invalid = client.post(
        TOOL_CALL_URL,
        headers=auth_headers,
        json={
            "userId": "user-1",
            "serverId": "srv-1",
            "toolName": "now",
            "callId": "call-4",
            "arguments": {},
        },
    ).json()
    assert invalid["code"] == 40004


def test_call_tool_unknown_server_returns_40005(client, auth_headers, monkeypatch):
    _patch(monkeypatch, FakeRegistry(server_error=McpError(40005, "MCP 服务不存在或未启用")))

    body = client.post(
        TOOL_CALL_URL,
        headers=auth_headers,
        json={
            "userId": "user-1",
            "serverId": "srv-404",
            "toolName": "now",
            "callId": "call-5",
            "arguments": {"city": "北京"},
        },
    ).json()

    assert body["code"] == 40005
