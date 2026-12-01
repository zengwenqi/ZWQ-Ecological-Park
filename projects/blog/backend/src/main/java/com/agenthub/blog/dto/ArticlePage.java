package com.agenthub.blog.dto;

import java.util.List;

/**
 * 文章分页结果。
 */
public record ArticlePage(
        long total,
        int page,
        int size,
        List<ArticleSummaryView> items) {
}
