package com.agenthub.conversation.vo;

import java.util.List;

/**
 * 消息视图，字段见 05 §12.0。
 */
public record MessageVO(
        String id,
        String conversationId,
        String role,
        String content,
        String status,
        String route,
        String model,
        String replyTo,
        List<CitationVO> citations,
        List<VersionBriefVO> versions,
        UsageVO usage,
        Integer latencyMs,
        Integer firstTokenMs,
        String finishReason,
        String errorCode,
        FeedbackVO feedback,
        List<ToolCallVO> tools,
        long createdAt) {
}
