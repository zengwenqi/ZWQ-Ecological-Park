package com.agenthub.conversation.vo;

/**
 * 消息反馈视图，{@code rating} 为 1 赞、-1 踩、0 无。
 */
public record FeedbackVO(int rating, String reason) {
}
