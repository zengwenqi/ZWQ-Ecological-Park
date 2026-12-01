package com.agenthub.conversation.vo;

/**
 * 反馈结果，契约见 05 §12.2：{@code {messageId,versionId,rating}}。
 */
public record FeedbackResultVO(String messageId, String versionId, int rating) {
}
