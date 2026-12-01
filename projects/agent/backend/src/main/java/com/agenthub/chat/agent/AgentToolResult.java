package com.agenthub.chat.agent;

/**
 * 工具调用结果事件，字段见 05 §11.7。
 */
public record AgentToolResult(
        String callId,
        String tool,
        String status,
        int durationMs,
        String summary,
        boolean truncated,
        String errorCode) {
}
