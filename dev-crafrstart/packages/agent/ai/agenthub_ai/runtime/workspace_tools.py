"""工作空间内置文件工具：列目录、读文件、写文件、删除文件。

写与删除会立即执行，随后向客户端推送 workspace_change 事件；
用户可在聊天页右侧看板查看行级 diff，并选择保留或还原。
"""

from __future__ import annotations

import json
import logging
import time
from typing import Any

from agenthub_ai import workspace_client
from agenthub_ai.mcp.safety import clip_arguments, truncate_result
from agenthub_ai.workspace_client import WorkspaceToolError

logger = logging.getLogger(__name__)

WORKSPACE_TOOL_NAMES = frozenset({
    "workspace_list",
    "workspace_read",
    "workspace_write",
    "workspace_delete",
})

TOOL_DEFINITIONS: list[dict[str, Any]] = [
    {
        "type": "function",
        "function": {
            "name": "workspace_list",
            "description": "列出当前会话绑定的工作空间目录。path 为相对绑定目录的路径，留空表示根目录。",
            "parameters": {
                "type": "object",
                "properties": {
                    "path": {"type": "string", "description": "相对路径，留空表示根目录"},
                },
                "required": [],
            },
        },
    },
    {
        "type": "function",
        "function": {
            "name": "workspace_read",
            "description": "读取工作空间中某个文本文件的内容。path 为相对绑定目录的路径。",
            "parameters": {
                "type": "object",
                "properties": {
                    "path": {"type": "string", "description": "文件相对路径，如 notes/todo.md"},
                },
                "required": ["path"],
            },
        },
    },
    {
        "type": "function",
        "function": {
            "name": "workspace_write",
            "description": (
                "在工作空间中新建或覆盖文本文件。写入会立即执行，"
                "用户可在右侧看板查看改动并选择保留或还原。"
            ),
            "parameters": {
                "type": "object",
                "properties": {
                    "path": {"type": "string", "description": "文件相对路径，如 src/main.py"},
                    "content": {"type": "string", "description": "完整的文件内容"},
                },
                "required": ["path", "content"],
            },
        },
    },
    {
        "type": "function",
        "function": {
            "name": "workspace_delete",
            "description": (
                "删除工作空间中的文件或目录。删除会立即执行，"
                "用户可在右侧看板选择保留删除结果或还原。"
            ),
            "parameters": {
                "type": "object",
                "properties": {
                    "path": {"type": "string", "description": "要删除的相对路径"},
                },
                "required": ["path"],
            },
        },
    },
]

_REACT_MAX_ATTEMPTS = 1


async def execute(call: dict[str, Any], ctx: Any) -> tuple[dict[str, Any], str]:
    """执行一次工作空间工具调用，返回状态记录与回填模型的 JSON 文本。"""

    tool_name = str(call.get("name") or "")
    call_id = str(call.get("callId") or "")
    arguments = call.get("arguments") if isinstance(call.get("arguments"), dict) else {}
    started = time.perf_counter()

    await ctx.sink.emit(
        "tool_call",
        {
            "callId": call_id,
            "tool": tool_name,
            "server": "workspace",
            "arguments": clip_arguments(arguments),
            "startedAt": int(time.time() * 1000),
        },
    )

    status = "success"
    error_code: int | None = None
    truncated = False
    summary = ""
    result: Any = None
    try:
        if ctx.allowed_tools is not None and tool_name.lower() not in ctx.allowed_tools:
            raise WorkspaceToolError("工具未授权")
        if not call.get("argumentsValid", True):
            raise WorkspaceToolError("工具参数不是合法 JSON")

        path = str(arguments.get("path") or "").strip()
        if tool_name == "workspace_list":
            result = await workspace_client.list_entries(
                ctx.settings, ctx.workspace_user_id, ctx.workspace_folder_id, path)
            summary = f"列出 {path or '/'}，共 {len(result or [])} 项"
        elif tool_name == "workspace_read":
            if not path:
                raise WorkspaceToolError("请指定要读取的文件路径")
            result = await workspace_client.read_file(
                ctx.settings, ctx.workspace_user_id, ctx.workspace_folder_id, path)
            summary = f"读取 {path} 成功"
        elif tool_name == "workspace_write":
            if not path:
                raise WorkspaceToolError("请指定要写入的文件路径")
            content = arguments.get("content")
            change = await workspace_client.write_file(
                ctx.settings, ctx.workspace_user_id, ctx.workspace_conversation_id,
                ctx.workspace_folder_id, path,
                content if isinstance(content, str) else str(content or ""),
            )
            result = change
            await _emit_change(ctx, change, "write", path)
            summary = _change_summary(change, "写入", path)
        elif tool_name == "workspace_delete":
            if not path:
                raise WorkspaceToolError("请指定要删除的路径")
            change = await workspace_client.delete_file(
                ctx.settings, ctx.workspace_user_id, ctx.workspace_conversation_id,
                ctx.workspace_folder_id, path,
            )
            result = change
            await _emit_change(ctx, change, "delete", path)
            summary = _change_summary(change, "删除", path)
        else:
            raise WorkspaceToolError(f"不支持的工具: {tool_name}")
    except WorkspaceToolError as exc:
        status = "failed"
        error_code = 40008
        summary = str(exc)[:500]
    except Exception as exc:
        logger.exception("workspace_tool_error", extra={"event": "workspace_tool_error", "tool": tool_name})
        status = "failed"
        error_code = 40008
        summary = f"工作空间工具执行失败：{exc}"

    duration_ms = int((time.perf_counter() - started) * 1000)
    await ctx.sink.emit(
        "tool_result",
        {
            "callId": call_id,
            "tool": tool_name,
            "status": status,
            "durationMs": duration_ms,
            "summary": summary[:500],
            "truncated": truncated,
            "errorCode": error_code,
        },
    )

    envelope: dict[str, Any] = {"tool": tool_name, "status": status, "truncated": truncated}
    if status == "success":
        envelope["data"] = result
    else:
        envelope["error"] = {"code": error_code, "message": summary[:200]}
    clipped, _ = truncate_result(envelope, ctx.settings.mcp.result_max_bytes)
    content = json.dumps(clipped, ensure_ascii=False, separators=(",", ":"), default=str)

    record: dict[str, Any] = {
        "callId": call_id,
        "tool": tool_name,
        "status": status,
        "durationMs": duration_ms,
        "truncated": truncated,
        "errorCode": error_code,
    }
    if ctx.settings.react.enabled:
        record["summary"] = summary[:500]
        record["attempts"] = _REACT_MAX_ATTEMPTS
    return record, content


async def _emit_change(ctx: Any, change: dict[str, Any], op: str, path: str) -> None:
    """把控制面返回的净变更摘要推给前端，用于展开右侧看板。"""

    await ctx.sink.emit(
        "workspace_change",
        {
            "changeId": str((change or {}).get("id") or ""),
            "conversationId": ctx.workspace_conversation_id,
            "op": str((change or {}).get("op") or op),
            "path": str((change or {}).get("path") or path),
            "status": str((change or {}).get("status") or "pending"),
            "additions": int((change or {}).get("additions") or 0),
            "deletions": int((change or {}).get("deletions") or 0),
            "revertible": bool((change or {}).get("revertible", True)),
        },
    )


def _change_summary(change: dict[str, Any], verb: str, fallback_path: str) -> str:
    path = str((change or {}).get("path") or fallback_path)
    if str((change or {}).get("status") or "") == "reverted":
        return f"{path} 的改动已与原始内容一致，变更记录已移除"
    additions = int((change or {}).get("additions") or 0)
    deletions = int((change or {}).get("deletions") or 0)
    return f"已{verb} {path}（+{additions}/-{deletions}），可在右侧看板确认或还原"
