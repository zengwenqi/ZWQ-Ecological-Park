package com.agenthub.blog.dto;

import java.time.LocalDateTime;

/**
 * 待打卡条目：记录店铺与来源（谁家的哪条打卡），便于回看原始安利。
 */
public record FoodWantView(
        String id,
        FoodSpotView spot,
        String sourceCheckinId,
        String sourceAuthor,
        String note,
        LocalDateTime createdAt) {
}
