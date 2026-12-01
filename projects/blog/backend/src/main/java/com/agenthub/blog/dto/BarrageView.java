package com.agenthub.blog.dto;

import java.time.LocalDateTime;

public record BarrageView(
        String id,
        String nickname,
        String content,
        String color,
        LocalDateTime createdAt
) {
}
