package com.agenthub.blog.dto;

import java.time.LocalDateTime;
import java.util.List;

public record MomentView(
        String id,
        String content,
        List<String> images,
        String mood,
        long likeCount,
        long commentCount,
        LocalDateTime createdAt,
        boolean mine
) {
}
