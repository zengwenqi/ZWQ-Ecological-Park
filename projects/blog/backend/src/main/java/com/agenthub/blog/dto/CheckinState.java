package com.agenthub.blog.dto;

/**
 * 打卡状态：checkedToday 决定按钮文案，streak 为当前连续天数。
 */
public record CheckinState(
        boolean checkedToday,
        long todayCount,
        long totalCount,
        int streak
) {
}
