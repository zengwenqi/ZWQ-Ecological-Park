package com.agenthub.system.vo;

/**
 * 系统告警通道展示对象，契约见 05 §12.27。
 */
public record SystemAlertChannelVO(
        String id,
        String name,
        String webhookUrl,
        String minLevel,
        String keyword,
        String quietStart,
        String quietEnd,
        boolean enabled,
        Long lastSentAt,
        String lastStatus,
        Long createdAt,
        Long updatedAt) {
}
