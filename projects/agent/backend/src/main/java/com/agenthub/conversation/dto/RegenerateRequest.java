package com.agenthub.conversation.dto;

/**
 * 重新生成请求，契约见 05 §12.2；{@code mode} 缺省时沿用会话默认模式。
 */
public record RegenerateRequest(String mode) {
}
