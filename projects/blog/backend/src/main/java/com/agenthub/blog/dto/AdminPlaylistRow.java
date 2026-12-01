package com.agenthub.blog.dto;

import java.time.LocalDateTime;

/**
 * 管理端歌单行：附带归属人昵称与曲目数，便于统一查看。
 */
public record AdminPlaylistRow(
        String id,
        String name,
        String kind,
        String description,
        int visibility,
        long ownerUserId,
        String ownerName,
        long trackCount,
        LocalDateTime createdAt) {
}
