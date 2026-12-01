"""MCP JSON-RPC 客户端：stdio 与 HTTP 两种传输（docs/04 §9.4、§9.6）。

只实现工具调用所需的最小协议集合：`initialize`、`tools/list`、`tools/call`。
所有异常统一映射为 `McpError`，由上层决定降级方式。
"""

from __future__ import annotations

import asyncio
import contextlib
import itertools
import json
import logging
import os
import time
from collections import deque
from dataclasses import dataclass, field
from typing import Any

import httpx

from agenthub_ai.mcp.errors import (
    McpError,
    MCP_CONFIG_INVALID,
    MCP_UNAVAILABLE,
    TOOL_EXEC_FAILED,
    TOOL_TIMEOUT,
)
from agenthub_ai.mcp.models import ServerSpec
from agenthub_ai.mcp.safety import assert_safe_url, extract_text
from agenthub_ai.settings import MCPSettings

logger = logging.getLogger(__name__)


@dataclass
class _StdioSession:
    process: asyncio.subprocess.Process
    last_used: float
    stderr_task: asyncio.Task[None] | None = None
    # 保留最近几行 stderr，进程异常退出时拼进错误信息，便于定位启动失败原因
    stderr_tail: deque[str] = field(default_factory=lambda: deque(maxlen=8))
    # 启动配置指纹：命令/参数/env 变更后必须重启进程，避免继续复用旧服务
    fingerprint: str = ""


@dataclass
class _HttpSession:
    session_id: str = ""
    last_used: float = 0.0
    headers: dict[str, str] = field(default_factory=dict)


class McpClient:
    """会话按服务复用；stdio 空闲超时惰性回收，HTTP 无状态重试一次。"""

    def __init__(
        self,
        settings: MCPSettings,
        transport: httpx.AsyncBaseTransport | None = None,
    ) -> None:
        self._cfg = settings
        self._transport = transport
        self._ids = itertools.count(1)
        self._stdio: dict[str, _StdioSession] = {}
        self._http: dict[str, _HttpSession] = {}
        self._locks: dict[str, asyncio.Lock] = {}

    def _lock(self, key: str) -> asyncio.Lock:
        lock = self._locks.get(key)
        if lock is None:
            lock = asyncio.Lock()
            self._locks[key] = lock
        return lock

    async def list_tools(self, server: ServerSpec, timeout_s: float | None = None) -> list[dict[str, Any]]:
        result = await self.request(
            server,
            "tools/list",
            {},
            timeout_s=timeout_s or self._cfg.sync_timeout_s,
        )
        tools = result.get("tools") if isinstance(result, dict) else None
        return [item for item in tools or [] if isinstance(item, dict)]

    async def call_tool(
        self,
        server: ServerSpec,
        tool_name: str,
        arguments: dict[str, Any],
        *,
        timeout_ms: int | None = None,
    ) -> Any:
        timeout_s = (timeout_ms or server.timeout_ms or self._cfg.call_timeout_ms) / 1000
        result = await self.request(
            server,
            "tools/call",
            {"name": tool_name, "arguments": arguments},
            timeout_s=timeout_s,
        )
        if isinstance(result, dict) and result.get("isError"):
            message = extract_text(result)[:200] or "工具执行失败"
            raise McpError(TOOL_EXEC_FAILED, message)
        return result

    async def request(
        self,
        server: ServerSpec,
        method: str,
        params: dict[str, Any],
        *,
        timeout_s: float,
    ) -> dict[str, Any]:
        try:
            async with asyncio.timeout(max(0.1, timeout_s)):
                if server.transport == "stdio":
                    return await self._stdio_request(server, method, params, timeout_s)
                return await self._http_request(server, method, params, timeout_s)
        except McpError:
            raise
        except (asyncio.TimeoutError, TimeoutError) as exc:
            raise McpError(TOOL_TIMEOUT, f"工具调用超时（{int(timeout_s)}s）") from exc
        except (OSError, httpx.TransportError) as exc:
            raise McpError(MCP_UNAVAILABLE, f"MCP 服务不可用: {type(exc).__name__}") from exc

    # ------------------------------------------------------------------ stdio

    async def _stdio_request(
        self,
        server: ServerSpec,
        method: str,
        params: dict[str, Any],
        timeout_s: float,
    ) -> dict[str, Any]:
        async with self._lock(f"stdio:{server.id}"):
            session = await self._ensure_stdio(server, timeout_s)
            try:
                return await self._stdio_call(session, method, params, timeout_s)
            except (McpError, TimeoutError, OSError):
                await self._drop_stdio(server.id)
                raise

    async def _ensure_stdio(self, server: ServerSpec, timeout_s: float) -> _StdioSession:
        fingerprint = json.dumps(
            {
                "command": server.command,
                "args": list(server.args),
                "env": dict(server.env),
            },
            sort_keys=True,
            ensure_ascii=False,
            default=str,
        )
        existing = self._stdio.get(server.id)
        if existing is not None:
            alive = existing.process.returncode is None
            fresh = time.monotonic() - existing.last_used <= self._cfg.session_idle_s
            if alive and fresh and existing.fingerprint == fingerprint:
                return existing
            await self._drop_stdio(server.id)

        if not server.command:
            raise McpError(MCP_CONFIG_INVALID, "stdio 服务缺少启动命令")
        env = os.environ.copy()
        env.update({str(key): str(value) for key, value in server.env.items()})
        try:
            process = await asyncio.create_subprocess_exec(
                server.command,
                *server.args,
                stdin=asyncio.subprocess.PIPE,
                stdout=asyncio.subprocess.PIPE,
                stderr=asyncio.subprocess.PIPE,
                env=env,
            )
        except OSError as exc:
            raise McpError(MCP_UNAVAILABLE, f"MCP 进程启动失败: {exc}") from exc

        session = _StdioSession(
            process=process, last_used=time.monotonic(), fingerprint=fingerprint
        )
        session.stderr_task = asyncio.create_task(self._drain_stderr(server, session))
        self._stdio[server.id] = session
        try:
            await self._stdio_call(
                session,
                "initialize",
                {
                    "protocolVersion": self._cfg.protocol_version,
                    "capabilities": {},
                    "clientInfo": {"name": "agenthub-ai", "version": "1.0.0"},
                },
                timeout_s,
            )
            await self._stdio_notify(session, "notifications/initialized", {})
        except (McpError, TimeoutError, OSError):
            await self._drop_stdio(server.id)
            raise
        return session

    async def _stdio_call(
        self,
        session: _StdioSession,
        method: str,
        params: dict[str, Any],
        timeout_s: float,
    ) -> dict[str, Any]:
        request_id = next(self._ids)
        await self._stdio_write(
            session,
            {"jsonrpc": "2.0", "id": request_id, "method": method, "params": params},
        )
        deadline = time.monotonic() + timeout_s
        while True:
            remaining = deadline - time.monotonic()
            if remaining <= 0:
                raise TimeoutError
            line = await asyncio.wait_for(session.process.stdout.readline(), timeout=remaining)
            if not line:
                raise McpError(MCP_UNAVAILABLE, await self._exit_detail(session))
            message = self._parse_message(line)
            if message is None or message.get("id") != request_id:
                continue
            session.last_used = time.monotonic()
            if "error" in message:
                raise McpError(TOOL_EXEC_FAILED, self._error_text(message["error"]))
            result = message.get("result")
            return result if isinstance(result, dict) else {"value": result}

    async def _stdio_notify(self, session: _StdioSession, method: str, params: dict[str, Any]) -> None:
        await self._stdio_write(session, {"jsonrpc": "2.0", "method": method, "params": params})

    async def _stdio_write(self, session: _StdioSession, payload: dict[str, Any]) -> None:
        stdin = session.process.stdin
        if stdin is None:
            raise McpError(MCP_UNAVAILABLE, "MCP 进程输入不可用")
        stdin.write((json.dumps(payload, ensure_ascii=False) + "\n").encode("utf-8"))
        await stdin.drain()

    async def _exit_detail(self, session: _StdioSession) -> str:
        """进程意外退出时给出退出码与最近的 stderr，避免只剩笼统的“服务不可用”。"""

        code = session.process.returncode
        if code is None:
            with contextlib.suppress(asyncio.TimeoutError):
                await asyncio.wait_for(session.process.wait(), timeout=0.3)
            code = session.process.returncode
        message = f"MCP 进程已退出（exit={code if code is not None else '未知'}）"
        tail = " | ".join(list(session.stderr_tail)[-3:])
        return f"{message}：{tail}" if tail else message

    async def _drain_stderr(self, server: ServerSpec, session: _StdioSession) -> None:
        stderr = session.process.stderr
        if stderr is None:
            return
        try:
            while True:
                line = await stderr.readline()
                if not line:
                    return
                text = line.decode("utf-8", "replace").strip()
                if text:
                    session.stderr_tail.append(text[:400])
                logger.debug(
                    "mcp_stdio_stderr",
                    extra={
                        "event": "mcp_stdio_stderr",
                        "serverId": server.id,
                        "length": len(line),
                        "preview": text[:200],
                    },
                )
        except asyncio.CancelledError:
            raise

    async def _drop_stdio(self, server_id: str) -> None:
        session = self._stdio.pop(server_id, None)
        if session is None:
            return
        if session.stderr_task is not None:
            session.stderr_task.cancel()
            with contextlib.suppress(asyncio.CancelledError):
                await session.stderr_task
        process = session.process
        if process.returncode is None:
            with contextlib.suppress(ProcessLookupError, OSError):
                process.terminate()
            with contextlib.suppress(asyncio.TimeoutError, ProcessLookupError):
                await asyncio.wait_for(process.wait(), timeout=1.0)
        if process.returncode is None:
            with contextlib.suppress(ProcessLookupError, OSError):
                process.kill()

    # ------------------------------------------------------------------- http

    async def _http_request(
        self,
        server: ServerSpec,
        method: str,
        params: dict[str, Any],
        timeout_s: float,
    ) -> dict[str, Any]:
        assert_safe_url(server.url, allow_loopback=self._cfg.allow_loopback)
        headers = {str(key): str(value) for key, value in server.headers.items()}
        cached = self._http.get(server.id)
        session_id = ""
        if cached is not None and time.monotonic() - cached.last_used <= self._cfg.session_idle_s:
            session_id = cached.session_id
        timeout = httpx.Timeout(timeout_s, connect=min(3.0, timeout_s))
        async with httpx.AsyncClient(
            timeout=timeout,
            transport=self._transport,
            follow_redirects=False,
        ) as client:
            if not session_id:
                init_result, session_id = await self._http_rpc(
                    client,
                    server,
                    "initialize",
                    {
                        "protocolVersion": self._cfg.protocol_version,
                        "capabilities": {},
                        "clientInfo": {"name": "agenthub-ai", "version": "1.0.0"},
                    },
                    headers,
                    "",
                )
                if not isinstance(init_result, dict):
                    raise McpError(MCP_UNAVAILABLE, "MCP 初始化响应不合法")
                with contextlib.suppress(McpError):
                    await self._http_notify(client, server, "notifications/initialized", headers, session_id)
                self._http[server.id] = _HttpSession(session_id=session_id, last_used=time.monotonic())
            try:
                result, session_id = await self._http_rpc(client, server, method, params, headers, session_id)
            except McpError:
                # 会话可能过期：丢弃缓存，下次请求重新初始化
                self._http.pop(server.id, None)
                raise
        if session_id:
            self._http[server.id] = _HttpSession(session_id=session_id, last_used=time.monotonic())
        return result if isinstance(result, dict) else {"value": result}

    async def _http_notify(
        self,
        client: httpx.AsyncClient,
        server: ServerSpec,
        method: str,
        headers: dict[str, str],
        session_id: str,
    ) -> None:
        await self._http_post(
            client,
            server,
            {"jsonrpc": "2.0", "method": method, "params": {}},
            headers,
            session_id,
        )

    async def _http_rpc(
        self,
        client: httpx.AsyncClient,
        server: ServerSpec,
        method: str,
        params: dict[str, Any],
        headers: dict[str, str],
        session_id: str,
    ) -> tuple[Any, str]:
        request_id = next(self._ids)
        response = await self._http_post(
            client,
            server,
            {"jsonrpc": "2.0", "id": request_id, "method": method, "params": params},
            headers,
            session_id,
        )
        body = self._parse_response(response)
        new_session = response.headers.get("mcp-session-id") or session_id
        if "error" in body:
            raise McpError(TOOL_EXEC_FAILED, self._error_text(body["error"]))
        return body.get("result"), new_session

    async def _http_post(
        self,
        client: httpx.AsyncClient,
        server: ServerSpec,
        payload: dict[str, Any],
        headers: dict[str, str],
        session_id: str,
    ) -> httpx.Response:
        request_headers = {
            "Content-Type": "application/json",
            "Accept": "application/json, text/event-stream",
            **headers,
        }
        if session_id:
            request_headers["Mcp-Session-Id"] = session_id
        try:
            response = await client.post(server.url, json=payload, headers=request_headers)
        except httpx.TimeoutException as exc:
            raise McpError(TOOL_TIMEOUT, "MCP 服务响应超时") from exc
        except httpx.TransportError as exc:
            raise McpError(MCP_UNAVAILABLE, f"MCP 服务连接失败: {type(exc).__name__}") from exc
        if response.status_code >= 400:
            raise McpError(MCP_UNAVAILABLE, f"MCP 服务返回 {response.status_code}")
        return response

    def _parse_response(self, response: httpx.Response) -> dict[str, Any]:
        content_type = response.headers.get("content-type", "")
        text = response.text
        if not text.strip():
            return {}
        if "text/event-stream" in content_type:
            message: dict[str, Any] = {}
            for line in text.splitlines():
                stripped = line.strip()
                if not stripped.startswith("data:"):
                    continue
                payload = stripped[5:].strip()
                if not payload or payload == "[DONE]":
                    continue
                parsed = self._parse_message(payload.encode("utf-8"))
                if parsed and ("result" in parsed or "error" in parsed):
                    message = parsed
            return message
        try:
            body = json.loads(text)
        except json.JSONDecodeError as exc:
            raise McpError(MCP_UNAVAILABLE, "MCP 响应不是合法 JSON") from exc
        return body if isinstance(body, dict) else {}

    @staticmethod
    def _parse_message(line: bytes) -> dict[str, Any] | None:
        try:
            payload = json.loads(line.decode("utf-8", "ignore").strip())
        except json.JSONDecodeError:
            return None
        return payload if isinstance(payload, dict) else None

    @staticmethod
    def _error_text(error: Any) -> str:
        if isinstance(error, dict):
            message = error.get("message") or error.get("data") or "MCP 调用失败"
            code = error.get("code")
            return f"{message}"[:200] if code is None else f"[{code}] {message}"[:200]
        return str(error)[:200]

    async def close(self) -> None:
        for server_id in list(self._stdio):
            await self._drop_stdio(server_id)
        self._http.clear()


_default_client: McpClient | None = None


def get_mcp_client(settings: MCPSettings | None = None) -> McpClient:
    global _default_client
    if _default_client is None:
        from agenthub_ai.settings import get_settings

        _default_client = McpClient(settings or get_settings().mcp)
    return _default_client


async def close_mcp_client() -> None:
    global _default_client
    if _default_client is not None:
        await _default_client.close()
        _default_client = None
