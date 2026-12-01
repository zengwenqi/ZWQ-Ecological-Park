package com.agenthub.conversation.vo;

/**
 * 会话分享管理视图，供会话所有者查看与撤销。
 *
 * <p>{@code active} 为 false 表示已撤销或已过期，此时链接不可访问。</p>
 */
public record ConversationShareVO(
        String id,
        String conversationId,
        String token,
        String url,
        String title,
        Long expiresAt,
        boolean revoked,
        boolean active,
        int viewCount,
        Long createdAt) {
}
