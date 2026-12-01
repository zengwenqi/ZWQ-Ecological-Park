package com.agenthub.blog.dto;

import java.time.LocalDateTime;

/**
 * 对外曲目信息：url 指向本服务的媒体代理，前端可直接交给 audio 播放；
 * coverUrl 为封面地址，空串表示历史曲目暂未补图；category 为广场栏目分类。
 */
public record MusicTrackView(
        String id,
        String title,
        String artist,
        String category,
        String url,
        String coverUrl,
        long sizeBytes,
        long playCount,
        long likeCount,
        int status,
        Long ownerUserId,
        String reviewNote,
        LocalDateTime createdAt) {
}
