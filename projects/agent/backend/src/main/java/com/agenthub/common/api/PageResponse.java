package com.agenthub.common.api;

import java.util.List;

/**
 * 游标分页响应：{@code items} 为当前页，{@code nextCursor} 为空表示没有更多。
 */
public record PageResponse<T>(List<T> items, String nextCursor, boolean hasMore) {

    public static <T> PageResponse<T> of(List<T> items, String nextCursor) {
        return new PageResponse<>(items, nextCursor, nextCursor != null);
    }
}
