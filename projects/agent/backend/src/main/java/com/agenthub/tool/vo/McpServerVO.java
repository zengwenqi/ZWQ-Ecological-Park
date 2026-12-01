package com.agenthub.tool.vo;

import java.util.List;
import java.util.Map;

/**
 * MCP 服务视图，契约见 05 §12.4。
 *
 * <p>普通用户仅拿到启用的健康服务摘要，敏感字段（command/url/env/headers）不返回。</p>
 */
public record McpServerVO(
        String id,
        String name,
        String slug,
        String transport,
        String command,
        List<String> args,
        Map<String, String> env,
        String url,
        Map<String, String> headers,
        boolean enabled,
        String healthStatus,
        Long lastCheckAt,
        int timeoutMs,
        List<ToolVO> tools) {
}
