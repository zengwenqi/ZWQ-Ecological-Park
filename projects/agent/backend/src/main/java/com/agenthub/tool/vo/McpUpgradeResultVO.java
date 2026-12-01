package com.agenthub.tool.vo;

/**
 * 模板升级结果；同步失败时 {@code synced=false}，配置已更新但工具清单可能为空。
 */
public record McpUpgradeResultVO(
        String serverId,
        String fromVersion,
        String toVersion,
        int toolCount,
        boolean synced,
        String healthStatus) {
}
