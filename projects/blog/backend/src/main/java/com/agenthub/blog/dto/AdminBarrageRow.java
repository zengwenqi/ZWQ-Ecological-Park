package com.agenthub.blog.dto;

import java.time.LocalDateTime;

public record AdminBarrageRow(
        String id,
        String nickname,
        String content,
        String color,
        int status,
        LocalDateTime createdAt
) {
}
