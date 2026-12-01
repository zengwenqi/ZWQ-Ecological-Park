package com.agenthub.announcement.vo;

/**
 * 公告视图，时间均为毫秒时间戳。
 *
 * <p>{@code status} 取值 draft / scheduled / published；{@code publishAt} 为定时或实际发布时间。</p>
 */
public record AnnouncementVO(
        String id,
        String title,
        String content,
        String level,
        String status,
        boolean pinned,
        String publisherName,
        Long publishAt,
        Long createdAt,
        Long expiresAt,
        /** 当前用户是否已读；管理端列表为 null */
        Boolean read) {
}
