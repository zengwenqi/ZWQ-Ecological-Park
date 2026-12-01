package com.agenthub.notification.vo;

/**
 * 单类通知的偏好，{@code locked} 为 true 表示该类型不可关闭（账号安全）。
 *
 * <p>免打扰时段使用东八区 HH:mm，跨零点（如 22:00-08:00）由服务端识别。</p>
 */
public record NotificationPreferenceVO(
        String type,
        boolean inApp,
        boolean locked,
        boolean dndEnabled,
        String dndStart,
        String dndEnd) {
}
