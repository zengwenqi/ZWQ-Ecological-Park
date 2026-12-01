package com.agenthub.blog.dto;

import java.util.List;

/**
 * 文章投稿 / 编辑入参。
 */
public record ArticleRequest(
        String title,
        String slug,
        String description,
        String contentMd,
        String type,
        List<String> tags,
        String cover,
        Integer no) {
}
