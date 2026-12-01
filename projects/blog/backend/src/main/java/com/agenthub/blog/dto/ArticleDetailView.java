package com.agenthub.blog.dto;

/**
 * 文章详情：概要 + Markdown 正文。
 */
public record ArticleDetailView(
        ArticleSummaryView article,
        String contentMd) {
}
