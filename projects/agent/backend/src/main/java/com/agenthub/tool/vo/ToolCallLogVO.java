package com.agenthub.tool.vo;

/**
 * 工具调用审计条目，契约见 05 §12.4 GET /tool-call-logs。
 */
public record ToolCallLogVO(
        String id,
        String traceId,
        String userId,
        String userName,
        String toolName,
        String status,
        int durationMs,
        String argsDigest,
        String resultDigest,
        long createdAt) {
}
