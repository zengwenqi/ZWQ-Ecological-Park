package com.agenthub.portal.feed;

import java.util.List;

/**
 * 文章索引页数据。
 *
 * @param source live / cache / stale / snapshot
 * @param stale  非实时数据时为 true，前端据此展示提示
 */
public record WritingPage(
        long total,
        int page,
        int size,
        List<WritingItem> items,
        String source,
        boolean stale,
        String fetchedAt) {

    public WritingPage {
        items = items == null ? List.of() : List.copyOf(items);
    }
}
