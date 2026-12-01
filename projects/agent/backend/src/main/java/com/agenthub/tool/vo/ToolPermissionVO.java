package com.agenthub.tool.vo;

/**
 * 工具授权条目，契约见 05 §12.4 GET /tool-permissions。
 */
public record ToolPermissionVO(String serverId, String serverName, String toolName, boolean allowed) {
}
