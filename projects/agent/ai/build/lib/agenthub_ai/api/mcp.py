"""MCP 内部接口：I-12 拉取配置、I-13 同步工具、I-14 执行工具（docs/05 §13.6）。"""

from __future__ import annotations

import logging
import time
from typing import Any

from fastapi import APIRouter, Depends
from pydantic import BaseModel, Field

from agenthub_ai.api.deps import require_internal_token
from agenthub_ai.infra.errors import ApiError, build_envelope
from agenthub_ai.mcp.client import get_mcp_client
from agenthub_ai.mcp.errors import McpError, TOOL_TIMEOUT
from agenthub_ai.mcp.registry import get_registry
from agenthub_ai.mcp.safety import (
    build_summary,
    scan_url_arguments,
    truncate_result,
)
from agenthub_ai.mcp.schema import arguments_size, ensure_arguments
from agenthub_ai.settings import get_settings

router = APIRouter(
    prefix="/internal/v1",
    tags=["internal"],
    dependencies=[Depends(require_internal_token)],
)
logger = logging.getLogger(__name__)


class SyncRequest(BaseModel):
    traceId: str | None = Field(default=None, max_length=64)


class ToolCallRequest(BaseModel):
    traceId: str | None = Field(default=None, max_length=64)
    userId: str = Field(min_length=1, max_length=64)
    serverId: str = Field(min_length=1, max_length=64)
    toolName: str = Field(min_length=1, max_length=96)
    callId: str = Field(min_length=1, max_length=64)
    arguments: dict[str, Any] = Field(default_factory=dict)
    timeoutMs: int | None = Field(default=None, ge=1000, le=60000)


@router.get("/mcp/servers")
async def list_servers(enabledOnly: bool = True) -> dict[str, Any]:
    registry = get_registry()
    try:
        servers = await registry.servers(enabled_only=enabledOnly)
    except Exception:
        logger.exception("mcp_servers_failed", extra={"event": "mcp_servers_failed"})
        raise ApiError(40005, "MCP 服务配置读取失败") from None

    items = [
        {
            "id": server.id,
            "name": server.name,
            "slug": server.slug,
            "transport": server.transport,
            "command": server.command,
            "args": list(server.args),
            "env": dict(server.env),
            "url": server.url,
            "headers": dict(server.headers),
            "timeoutMs": server.timeout_ms,
            "healthStatus": server.health_status,
            "tools": [
                {
                    "name": tool.name,
                    "description": tool.description,
                    "inputSchema": tool.input_schema,
                }
                for tool in server.tools
            ],
        }
        for server in servers
    ]
    logger.info(
        "mcp_servers_listed",
        extra={
            "event": "mcp_servers_listed",
            "enabledOnly": enabledOnly,
            "serverCount": len(items),
        },
    )
    return build_envelope(data={"items": items})


@router.post("/mcp/servers/{serverId}/sync")
async def sync_server(serverId: str, payload: SyncRequest) -> dict[str, Any]:
    registry = get_registry()
    # 同步发生在管理端新建/修改配置之后，强制重载，避免 60s 缓存读到旧命令或旧地址
    registry.invalidate()
    try:
        result = await registry.sync(serverId)
    except McpError as exc:
        raise ApiError(exc.code, exc.message) from exc
    if result.get("errorCode") is not None:
        logger.warning(
            "mcp_sync_unhealthy",
            extra={
                "event": "mcp_sync_unhealthy",
                "serverId": serverId,
                "code": result["errorCode"],
                "errorMessage": result.get("errorMessage"),
            },
        )
        detail = result.get("errorMessage")
        message = f"MCP 服务不可用：{detail}" if detail else "MCP 服务不可用"
        return build_envelope(code=result["errorCode"], message=message, data=result)
    return build_envelope(data=result)


@router.post("/mcp/tools/call")
async def call_tool(payload: ToolCallRequest) -> dict[str, Any]:
    cfg = get_settings().mcp
    registry = get_registry()
    # 试用是管理端动作，强制重载以便刚创建或修改的服务立即生效
    registry.invalidate()
    try:
        server = await registry.get_server(payload.serverId)
    except McpError as exc:
        raise ApiError(exc.code, exc.message) from exc

    tool = server.tool(payload.toolName)
    if tool is None:
        raise ApiError(40006, f"工具不存在: {payload.toolName}")
    if arguments_size(payload.arguments) > cfg.args_max_bytes:
        raise ApiError(40004, "工具参数超过大小限制")
    try:
        ensure_arguments(tool.input_schema, payload.arguments)
        scan_url_arguments(payload.arguments, allow_loopback=cfg.allow_loopback)
    except McpError as exc:
        raise ApiError(exc.code, exc.message) from exc

    timeout_ms = min(max(payload.timeoutMs or server.timeout_ms, 1000), 60000)
    started = time.perf_counter()
    logger.info(
        "mcp_tool_call_start",
        extra={
            "event": "mcp_tool_call_start",
            "serverId": server.id,
            "tool": tool.public_name,
            "callId": payload.callId,
        },
    )
    try:
        raw = await get_mcp_client(cfg).call_tool(
            server,
            tool.name,
            payload.arguments,
            timeout_ms=timeout_ms,
        )
    except McpError as exc:
        status = "timeout" if exc.code == TOOL_TIMEOUT else "failed"
        duration = int((time.perf_counter() - started) * 1000)
        logger.warning(
            "mcp_tool_call_failed",
            extra={
                "event": "mcp_tool_call_failed",
                "serverId": server.id,
                "tool": tool.public_name,
                "callId": payload.callId,
                "status": status,
                "code": exc.code,
                "durationMs": duration,
            },
        )
        return build_envelope(
            data={
                "callId": payload.callId,
                "status": status,
                "result": None,
                "resultDigest": exc.message[:500],
                "durationMs": duration,
                "truncated": False,
                "errorCode": exc.code,
            }
        )

    result, truncated = truncate_result(raw, cfg.api_result_max_bytes)
    duration = int((time.perf_counter() - started) * 1000)
    logger.info(
        "mcp_tool_call_end",
        extra={
            "event": "mcp_tool_call_end",
            "serverId": server.id,
            "tool": tool.public_name,
            "callId": payload.callId,
            "status": "success",
            "truncated": truncated,
            "durationMs": duration,
        },
    )
    return build_envelope(
        data={
            "callId": payload.callId,
            "status": "success",
            "result": result,
            "resultDigest": build_summary(raw),
            "durationMs": duration,
            "truncated": truncated,
            "errorCode": None,
        }
    )
