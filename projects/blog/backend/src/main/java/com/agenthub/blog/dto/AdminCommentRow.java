package com.agenthub.blog.dto;

import java.time.LocalDateTime;

/**
 * 管理端评论行：带归属对象与父级信息，便于站长定位与处理。
 */
public record AdminCommentRow(
        String id,
        String targetType,
        String targetId,
        String parentId,
        String nickname,
        String content,
        String website,
        String ip,
        int status,
        LocalDateTime createdAt
) {
}
