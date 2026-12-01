package com.agenthub.blog.dto;

/**
 * 文章审核入参：status 取 draft / review / published / rejected。
 */
public record ArticleReviewRequest(String status, String note) {
}
