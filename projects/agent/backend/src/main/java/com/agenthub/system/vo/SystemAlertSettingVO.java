package com.agenthub.system.vo;

/**
 * 系统告警外部通道配置视图，契约见 05 §12.25。
 *
 * <p>{@code quietActive} 表示当前时刻是否处于静默时段，便于管理端提示。</p>
 */
public record SystemAlertSettingVO(
        boolean enabled,
        String webhookUrl,
        String quietStart,
        String quietEnd,
        boolean quietActive,
        Long updatedAt) {
}
