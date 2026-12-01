package com.agenthub.notification.vo;

/**
 * 通知条目，时间统一为毫秒时间戳（UTC 瞬时）。
 */
public record NotificationVO(
        String id,
        String type,
        String level,
        String title,
        String content,
        String link,
        boolean read,
        Long createdAt,
        Long readAt) {
}
