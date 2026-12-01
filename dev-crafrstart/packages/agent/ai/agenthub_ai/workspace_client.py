"""控制面工作空间内部工具客户端（Java → 智能面反调）。

列目录、读文件、写文件与删除都立即执行；写/删返回净变更摘要，
用户在前端右侧看板事后保留或还原。
"""

from __future__ import annotations

import logging
from typing import Any

import httpx

from agenthub_ai.settings import Settings

logger = logging.getLogger(__name__)

# 控制面统一挂在 /api/v1 上下文下，内部接口同样带该前缀
BASE_PATH = "/api/v1/internal/workspace"


class WorkspaceToolError(Exception):
    """工作空间工具调用失败，消息可直接回填模型。"""


async def _request(settings: Settings, method: str, path: str, payload: dict[str, Any] | None = None,
                   timeout_s: float = 10.0) -> Any:
    url = settings.java_base_url.rstrip("/") + BASE_PATH + path
    headers = {"X-Internal-Token": settings.internal_token}
    try:
        async with httpx.AsyncClient(timeout=timeout_s) as client:
            if method == "GET":
                response = await client.get(url, headers=headers)
            else:
                response = await client.post(url, json=payload or {}, headers=headers)
    except httpx.HTTPError as exc:
        logger.warning(
            "workspace_request_failed",
            extra={"event": "workspace_request_failed", "path": path},
            exc_info=True,
        )
        raise WorkspaceToolError("工作空间服务不可用，请稍后重试") from exc

    if response.status_code >= 400:
        raise WorkspaceToolError(f"工作空间服务返回 {response.status_code}")
    try:
        body = response.json()
    except ValueError as exc:
        raise WorkspaceToolError("工作空间服务响应格式异常") from exc
    if int(body.get("code") or 0) != 0:
        raise WorkspaceToolError(str(body.get("message") or "工作空间操作失败"))
    return body.get("data")


async def list_entries(settings: Settings, user_id: str, folder_id: str, path: str) -> Any:
    return await _request(settings, "POST", "/tools/list", {
        "userId": user_id,
        "folderId": folder_id,
        "path": path,
    })


async def read_file(settings: Settings, user_id: str, folder_id: str, path: str) -> Any:
    return await _request(settings, "POST", "/tools/read", {
        "userId": user_id,
        "folderId": folder_id,
        "path": path,
    })


async def write_file(settings: Settings, user_id: str, conversation_id: str, folder_id: str,
                     path: str, content: str) -> dict[str, Any]:
    return await _request(settings, "POST", "/tools/write", {
        "userId": user_id,
        "conversationId": conversation_id,
        "folderId": folder_id,
        "path": path,
        "content": content,
    }, timeout_s=30.0)


async def delete_file(settings: Settings, user_id: str, conversation_id: str, folder_id: str,
                      path: str) -> dict[str, Any]:
    return await _request(settings, "POST", "/tools/delete", {
        "userId": user_id,
        "conversationId": conversation_id,
        "folderId": folder_id,
        "path": path,
    }, timeout_s=30.0)
