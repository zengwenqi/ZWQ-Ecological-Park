package com.agenthub.blog.dto;

import java.time.LocalDateTime;

/**
 * 管理端食记行：公共与私有打卡统一查看，附点赞/阅读量便于维护。
 */
public record AdminFoodRow(
        String id,
        String spotId,
        String spotName,
        String city,
        String verdict,
        Integer rating,
        String content,
        String authorName,
        String visibility,
        long likeCount,
        long viewCount,
        LocalDateTime createdAt) {
}
