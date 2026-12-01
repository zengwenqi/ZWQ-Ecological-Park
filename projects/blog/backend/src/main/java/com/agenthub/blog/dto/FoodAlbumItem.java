package com.agenthub.blog.dto;

import java.time.LocalDateTime;

/** 相册里的一个像素：一张图或一段视频，带回所属打卡与店铺信息。 */
public record FoodAlbumItem(
        String checkinId,
        String type,
        String url,
        String spotId,
        String spotName,
        String city,
        String category,
        String verdict,
        String visibility,
        LocalDateTime createdAt) {
}
