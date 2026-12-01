package com.agenthub.blog.dto;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 管理端动态行：匿名访客发布的内容需要站长可见、可隐藏、可删除。
 */
public record AdminMomentRow(
        String id,
        String visitorId,
        String content,
        List<String> images,
        String mood,
        int status,
        LocalDateTime createdAt
) {
}
