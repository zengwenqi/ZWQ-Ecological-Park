package com.agenthub.tool.entity;

import java.util.Map;

/**
 * 单个 MCP 工具定义，缓存于 {@code tools_json}。
 *
 * @param toolName    工具名，不含服务前缀
 * @param description 说明
 * @param parameters  JSON Schema 对象
 */
public record ToolDefinition(String toolName, String description, Map<String, Object> parameters) {
}
