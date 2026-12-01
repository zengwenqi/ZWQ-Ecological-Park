package com.agenthub.announcement.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * 发布公告：级别缺省 info，状态缺省 published（立即发布）。
 *
 * <p>{@code status=scheduled} 时必须提供未来的 {@code publishAt}；
 * {@code status=draft} 时忽略 {@code publishAt}。</p>
 */
public record CreateAnnouncementRequest(
        @NotBlank(message = "公告标题不能为空")
        @Size(max = 120, message = "公告标题长度不能超过 120")
        String title,

        @NotBlank(message = "公告正文不能为空")
        @Size(max = 1000, message = "公告正文长度不能超过 1000")
        String content,

        @Size(max = 16, message = "公告级别不合法")
        String level,

        /** draft | scheduled | published，缺省 published */
        @Size(max = 16, message = "公告状态不合法")
        String status,

        /** 定时发布时间，毫秒时间戳 */
        Long publishAt,

        /** 是否置顶 */
        Boolean pinned,

        /** 过期时间，毫秒时间戳；为空表示长期有效 */
        Long expiresAt) {
}
