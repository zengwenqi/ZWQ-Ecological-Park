package com.agenthub.conversation.vo;

/**
 * 消息内的工具调用条目，历史消息重新进入会话时供工具时间线展示。
 *
 * <p>字段与前端 {@code ToolCall} 对齐；参数原文不回传（仅审计摘要），避免撑大历史响应。</p>
 */
public record ToolCallVO(
        String callId,
        String tool,
        String server,
        String status,
        Integer durationMs,
        String summary,
        String errorCode,
        long startedAt) {

    public ToolCallVO {
        server = "";
    }
}
