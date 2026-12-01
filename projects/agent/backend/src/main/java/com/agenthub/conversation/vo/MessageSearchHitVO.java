package com.agenthub.conversation.vo;

/**
 * 会话内消息搜索命中项，{@code snippet} 已按关键词截取上下文。
 */
public record MessageSearchHitVO(
        String messageId,
        String role,
        String snippet,
        Long createdAt) {
}
