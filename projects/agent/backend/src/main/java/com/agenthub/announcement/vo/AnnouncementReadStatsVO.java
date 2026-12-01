package com.agenthub.announcement.vo;

/**
 * 公告阅读统计：已读人数与当前有效用户总数。
 */
public record AnnouncementReadStatsVO(
        String announcementId,
        long readCount,
        long totalUsers) {
}
