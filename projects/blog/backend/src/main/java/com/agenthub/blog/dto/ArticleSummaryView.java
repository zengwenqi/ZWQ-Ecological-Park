package com.agenthub.blog.dto;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 文章概要：列表页与审核列表使用，不含正文。
 */
public record ArticleSummaryView(
        String id,
        String slug,
        String title,
        String description,
        String type,
        List<String> tags,
        String cover,
        Integer no,
        long viewCount,
        long likeCount,
        Long authorUserId,
        String authorName,
        String status,
        String rejectReason,
        LocalDateTime publishedAt,
        LocalDateTime createdAt,
        LocalDateTime updatedAt) {
}
