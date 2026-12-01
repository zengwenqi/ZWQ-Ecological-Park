package com.agenthub.portal.feed;

import java.util.List;

/**
 * 门户侧的文章摘要，字段与博客公开列表对齐，url 已转为博客前端地址。
 */
public record WritingItem(
        String id,
        String slug,
        String title,
        String description,
        List<String> tags,
        String publishedAt,
        long viewCount,
        String url) {

    public WritingItem {
        tags = tags == null ? List.of() : List.copyOf(tags);
    }
}
