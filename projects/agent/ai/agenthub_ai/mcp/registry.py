"""MCP 服务注册表：只读投影 Java 侧的 `mcp_server`（docs/04 §9.2）。

Python 不写 `mcp_server`；同步结果由 Java 回写。因此这里只做 60s 缓存加载，
配置变更时由 Java 调 I-12 的下一次请求自然刷新，或由管理端触发 `invalidate`。
"""

from __future__ import annotations

import asyncio
import json
import logging
import time
from typing import Any

from agenthub_ai.infra.db import DatabaseUnavailable, MySqlDatabase, get_database
from agenthub_ai.mcp.client import McpClient, get_mcp_client
from agenthub_ai.mcp.errors import (
    McpError,
    MCP_UNAVAILABLE,
    TOOL_NOT_FOUND,
    TOOL_UNAUTHORIZED,
)
from agenthub_ai.mcp.models import ServerSpec, ToolSpec
from agenthub_ai.mcp.schema import sanitize_schema
from agenthub_ai.settings import MCPSettings, get_settings

logger = logging.getLogger(__name__)

_SELECT_SQL = """
SELECT id, name, slug, transport, command, args_json, env_json, url, headers_json,
       enabled, health_status, timeout_ms, tools_json
FROM mcp_server
WHERE deleted = 0
"""


class McpRegistry:
    """服务与工具清单的进程内缓存，TTL 默认 60s。"""

    def __init__(
        self,
        settings: MCPSettings | None = None,
        database: MySqlDatabase | None = None,
        client: McpClient | None = None,
    ) -> None:
        self._cfg = settings or get_settings().mcp
        self._database = database
        self._client = client
        self._servers: list[ServerSpec] | None = None
        self._loaded_at = 0.0
        self._lock = asyncio.Lock()

    def _db(self) -> MySqlDatabase:
        return self._database or get_database()

    def _mcp_client(self) -> McpClient:
        if self._client is None:
            self._client = get_mcp_client(self._cfg)
        return self._client

    def invalidate(self) -> None:
        self._servers = None
        self._loaded_at = 0.0

    async def servers(self, *, enabled_only: bool = True, refresh: bool = False) -> list[ServerSpec]:
        async with self._lock:
            fresh = (
                self._servers is not None
                and not refresh
                and time.monotonic() - self._loaded_at <= self._cfg.tools_cache_ttl_s
            )
            if not fresh:
                self._servers = await self._load()
                self._loaded_at = time.monotonic()
            items = list(self._servers or [])
        return [item for item in items if item.enabled] if enabled_only else items

    async def get_server(self, server_id: str, *, include_disabled: bool = False) -> ServerSpec:
        for server in await self.servers(enabled_only=not include_disabled):
            if server.id == server_id:
                return server
        raise McpError(MCP_UNAVAILABLE, "MCP 服务不存在或未启用")

    async def resolve(
        self,
        tool_name: str,
        *,
        allowed: set[str] | list[str] | None = None,
        enabled_only: bool = True,
    ) -> tuple[ServerSpec, ToolSpec]:
        public = (tool_name or "").strip().lower()
        if allowed is not None:
            allowed_set = {item.lower() for item in allowed}
            if public not in allowed_set:
                raise McpError(TOOL_UNAUTHORIZED, f"工具未授权: {public}")
        slug = public.split(".", 1)[0] if "." in public else ""
        if not slug:
            raise McpError(TOOL_NOT_FOUND, f"工具名不合法: {public}")
        for server in await self.servers(enabled_only=enabled_only):
            if server.slug != slug:
                continue
            tool = server.tool(public)
            if tool is not None:
                return server, tool
        raise McpError(TOOL_NOT_FOUND, f"工具不存在: {public}")

    async def tool_definitions(self, allowed: list[str] | set[str] | None) -> list[dict[str, Any]]:
        """只把白名单内、服务健康的工具注入模型。"""

        wanted = {item.lower() for item in (allowed or [])}
        if not wanted:
            return []
        definitions: list[dict[str, Any]] = []
        for server in await self.servers(enabled_only=True):
            if server.health_status == "unhealthy":
                continue
            for tool in server.tools:
                if tool.public_name in wanted:
                    definitions.append(tool.to_openai())
        return definitions

    async def tool_aliases(self, allowed: list[str] | set[str] | None) -> dict[str, str]:
        """模型函数名 → 对外逻辑名（点号形式），用于回填工具调用。"""

        wanted = {item.lower() for item in (allowed or [])}
        if not wanted:
            return {}
        aliases: dict[str, str] = {}
        for server in await self.servers(enabled_only=True):
            if server.health_status == "unhealthy":
                continue
            for tool in server.tools:
                if tool.public_name in wanted:
                    aliases[tool.model_name] = tool.public_name
        return aliases

    async def sync(self, server_id: str) -> dict[str, Any]:
        """I-13：探测服务并返回最新工具清单，由 Java 负责回写。"""

        started = time.perf_counter()
        synced_at = int(time.time() * 1000)
        server = await self.get_server(server_id, include_disabled=True)
        try:
            raw_tools = await self._mcp_client().list_tools(server, timeout_s=self._cfg.sync_timeout_s)
        except McpError as exc:
            logger.warning(
                "mcp_sync_failed",
                extra={
                    "event": "mcp_sync_failed",
                    "serverId": server.id,
                    "code": exc.code,
                    "errorMessage": exc.message,
                    "durationMs": int((time.perf_counter() - started) * 1000),
                },
            )
            return {
                "serverId": server.id,
                "healthStatus": "unhealthy",
                "tools": [],
                "syncedAt": synced_at,
                "durationMs": int((time.perf_counter() - started) * 1000),
                "errorCode": exc.code,
                "errorMessage": exc.message,
            }

        tools = [
            {
                "name": name,
                "description": description,
                "inputSchema": sanitize_schema(
                    schema,
                    max_depth=self._cfg.tool_schema_max_depth,
                    max_props=self._cfg.tool_schema_max_props,
                    max_enum=self._cfg.tool_schema_max_enum,
                    description_max_chars=self._cfg.tool_description_max_chars,
                ),
            }
            for name, description, schema in (_normalize_tool(item) for item in raw_tools)
            if name
        ]
        self.invalidate()
        logger.info(
            "mcp_sync_end",
            extra={
                "event": "mcp_sync_end",
                "serverId": server.id,
                "toolCount": len(tools),
                "durationMs": int((time.perf_counter() - started) * 1000),
            },
        )
        return {
            "serverId": server.id,
            "healthStatus": "healthy",
            "tools": tools,
            "syncedAt": synced_at,
            "durationMs": int((time.perf_counter() - started) * 1000),
            "errorCode": None,
        }

    async def _load(self) -> list[ServerSpec]:
        try:
            rows = await self._db().query(_SELECT_SQL)
        except DatabaseUnavailable as exc:
            logger.warning(
                "mcp_registry_unavailable",
                extra={"event": "mcp_registry_unavailable", "reason": str(exc)[:120]},
            )
            return []
        servers = [self._to_server(row) for row in rows]
        logger.info(
            "mcp_registry_loaded",
            extra={"event": "mcp_registry_loaded", "serverCount": len(servers)},
        )
        return servers

    def _to_server(self, row: dict[str, Any]) -> ServerSpec:
        slug = str(row.get("slug") or "").lower()
        server_id = str(row.get("id") or "")
        raw_tools = _json_value(row.get("tools_json"))
        if isinstance(raw_tools, dict):
            raw_tools = raw_tools.get("tools")
        tools: list[ToolSpec] = []
        for item in raw_tools or []:
            if not isinstance(item, dict):
                continue
            name, description, schema = _normalize_tool(item)
            if not name:
                continue
            tools.append(
                ToolSpec(
                    server_id=server_id,
                    server_slug=slug,
                    name=name,
                    description=description,
                    input_schema=sanitize_schema(
                        schema,
                        max_depth=self._cfg.tool_schema_max_depth,
                        max_props=self._cfg.tool_schema_max_props,
                        max_enum=self._cfg.tool_schema_max_enum,
                        description_max_chars=self._cfg.tool_description_max_chars,
                    ),
                )
            )
        return ServerSpec(
            id=server_id,
            name=str(row.get("name") or ""),
            slug=slug,
            transport=str(row.get("transport") or "stdio").lower(),
            command=str(row.get("command") or ""),
            args=[str(item) for item in (_json_value(row.get("args_json")) or [])],
            env=_string_map(_json_value(row.get("env_json"))),
            url=str(row.get("url") or ""),
            headers=_string_map(_json_value(row.get("headers_json"))),
            timeout_ms=int(row.get("timeout_ms") or self._cfg.call_timeout_ms),
            health_status=str(row.get("health_status") or "unknown"),
            enabled=bool(row.get("enabled", 1)),
            tools=tools,
        )


def _normalize_tool(item: dict[str, Any]) -> tuple[str, str, Any]:
    name = str(item.get("name") or item.get("toolName") or "").strip()
    description = " ".join(str(item.get("description") or "").split())[:512]
    schema = item.get("inputSchema")
    if not isinstance(schema, dict):
        schema = item.get("parameters") if isinstance(item.get("parameters"), dict) else {}
    return name, description, schema


def _json_value(value: Any) -> Any:
    if isinstance(value, (bytes, bytearray)):
        value = value.decode("utf-8", "ignore")
    if isinstance(value, str):
        try:
            return json.loads(value)
        except json.JSONDecodeError:
            return None
    return value


def _string_map(value: Any) -> dict[str, str]:
    if not isinstance(value, dict):
        return {}
    return {str(key): str(item) for key, item in value.items() if isinstance(item, (str, int, float, bool))}


_registry: McpRegistry | None = None


def get_registry() -> McpRegistry:
    global _registry
    if _registry is None:
        _registry = McpRegistry()
    return _registry


def reset_registry() -> None:
    global _registry
    _registry = None
