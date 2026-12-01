package com.agenthub.tool.vo;

/**
 * 一键安装结果。
 */
public record McpInstallResultVO(
        String serverId,
        String name,
        String slug,
        String version,
        int toolCount,
        String healthStatus) {
}
