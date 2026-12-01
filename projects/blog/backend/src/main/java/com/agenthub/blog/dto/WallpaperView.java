package com.agenthub.blog.dto;

import java.time.LocalDateTime;

/**
 * 站内背景条目：图片或视频。
 * scene 为使用场景，tone 为画面色调，edition 为期数/栏目；
 * active=1 表示该场景当前生效的一套。
 */
public record WallpaperView(
        String id,
        String name,
        String type,
        String scene,
        String tone,
        String edition,
        String url,
        String coverUrl,
        boolean active,
        long sizeBytes,
        LocalDateTime createdAt) {
}
