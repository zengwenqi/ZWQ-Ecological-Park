package com.agenthub.blog.dto;

import java.time.LocalDateTime;

/**
 * 歌单概要：列表页只返回概要，详情页再按需拉取曲目。
 */
public record PlaylistView(
        String id,
        String name,
        String description,
        String coverUrl,
        String kind,
        int visibility,
        long trackCount,
        boolean editable,
        Long ownerUserId,
        LocalDateTime createdAt,
        LocalDateTime updatedAt) {
}
