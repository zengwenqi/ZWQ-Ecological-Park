package com.agenthub.conversation.vo;

/**
 * 停止生成结果，契约见 05 §12.2：已结束时 {@code stopped=false}。
 */
public record StopVO(boolean stopped, String messageId) {
}
