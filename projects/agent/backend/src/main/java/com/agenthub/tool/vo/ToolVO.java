package com.agenthub.tool.vo;

import java.util.Map;

/**
 * 工具视图，契约见 05 §12.0 ToolVO。
 */
public record ToolVO(
        String name,
        String serverId,
        String serverName,
        String description,
        Map<String, Object> parameters,
        boolean authorized,
        String healthStatus) {
}
