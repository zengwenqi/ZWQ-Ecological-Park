package com.agenthub.blog.dto;

import java.time.LocalDateTime;

/**
 * 作者主页的文章卡片：只暴露已发布内容。
 */
public record AuthorArticleView(
        String id,
        String slug,
        String title,
        String description,
        String cover,
        LocalDateTime publishedAt) {
}
