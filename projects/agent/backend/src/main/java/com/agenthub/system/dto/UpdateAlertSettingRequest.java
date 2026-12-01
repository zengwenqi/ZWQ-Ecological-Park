package com.agenthub.system.dto;

/**
 * 更新系统告警外部通道配置，契约见 05 §12.25。
 *
 * @param quietStart 静默开始 HH:mm，与 quietEnd 同时填写或同时留空
 * @param quietEnd   静默结束 HH:mm，支持跨天（如 23:00 - 07:00）
 */
public record UpdateAlertSettingRequest(
        Boolean enabled,
        String webhookUrl,
        String quietStart,
        String quietEnd) {
}
