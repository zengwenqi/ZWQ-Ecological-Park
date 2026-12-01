package com.agenthub.conversation.dto;

/**
 * 创建会话分享请求。
 *
 * @param expiresInDays 有效天数，null 或 0 表示永久有效，最大 365
 * @param title         分享标题，缺省使用会话标题
 */
public record CreateConversationShareRequest(Integer expiresInDays, String title) {
}
