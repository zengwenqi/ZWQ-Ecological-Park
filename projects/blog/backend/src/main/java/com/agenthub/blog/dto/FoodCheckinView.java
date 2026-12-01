package com.agenthub.blog.dto;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 食记视图：带上作者、点赞/种草状态，前端据此直接渲染卡片。
 */
public record FoodCheckinView(
        String id,
        FoodSpotView spot,
        String verdict,
        Integer rating,
        String content,
        List<FoodMediaView> media,
        String visibility,
        long likeCount,
        long wantCount,
        long viewCount,
        boolean liked,
        boolean wanted,
        boolean mine,
        String authorName,
        String authorAvatar,
        LocalDateTime createdAt,
        /** 本次发布是否把「待打卡」里的同一家店转正成正式记录（仅创建接口会返回 true） */
        boolean fromWant) {
}
