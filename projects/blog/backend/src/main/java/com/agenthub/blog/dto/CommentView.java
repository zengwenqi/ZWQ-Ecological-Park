package com.agenthub.blog.dto;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 评论视图：replies 仅根评论带一层回复；replyTo 为被回复者昵称。
 */
public record CommentView(
        String id,
        String nickname,
        String website,
        String content,
        LocalDateTime createdAt,
        int likeCount,
        boolean owner,
        String replyTo,
        List<CommentView> replies
) {
}
