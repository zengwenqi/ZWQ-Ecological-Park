package com.agenthub.blog.dto;

import java.time.LocalDate;
import java.time.LocalDateTime;

/**
 * 管理端打卡记录：只读展示，visitorId 较长由前端截断显示。
 */
public record AdminCheckinRow(
        String id,
        String visitorId,
        String nickname,
        LocalDate checkinDate,
        Integer streak,
        String note,
        LocalDateTime createdAt
) {
}
