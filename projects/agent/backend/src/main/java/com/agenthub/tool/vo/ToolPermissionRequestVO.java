package com.agenthub.tool.vo;

/**
 * 工具权限申请视图，username/nickname/serverName 由服务端批量回填。
 */
public record ToolPermissionRequestVO(
        String id,
        String userId,
        String username,
        String nickname,
        String serverId,
        String serverName,
        String toolName,
        String reason,
        String status,
        String decidedBy,
        Long decidedAt,
        String rejectReason,
        Long createdAt) {
}
