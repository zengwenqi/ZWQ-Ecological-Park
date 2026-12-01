package com.agenthub.tool.entity;

import java.util.List;

/**
 * {@code mcp_server.tools_json} 的包装结构，让 Jackson 能还原带泛型的工具清单。
 */
public record ToolCatalog(List<ToolDefinition> tools) {

    public static ToolCatalog of(List<ToolDefinition> tools) {
        return new ToolCatalog(tools == null ? List.of() : tools);
    }

    public List<ToolDefinition> safeTools() {
        return tools == null ? List.of() : tools;
    }
}
