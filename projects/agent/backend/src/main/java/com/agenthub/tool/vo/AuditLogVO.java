package com.agenthub.tool.vo;

import java.util.Map;

/**
 * 审计日志条目，契约见 05 §12.9 GET /admin/audit-logs。
 */
public record AuditLogVO(
        String id,
        String traceId,
        String userId,
        String userName,
        String action,
        String resourceType,
        String resourceId,
        Map<String, Object> detail,
        String ip,
        String result,
        long createdAt) {
}
