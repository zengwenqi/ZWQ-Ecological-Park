package com.agenthub.conversation.vo;

/**
 * 版本摘要，字段见 05 §12.0。
 */
public record VersionBriefVO(
        String id,
        int versionNo,
        boolean active,
        String model,
        String route,
        long createdAt,
        FeedbackVO feedback) {
}
