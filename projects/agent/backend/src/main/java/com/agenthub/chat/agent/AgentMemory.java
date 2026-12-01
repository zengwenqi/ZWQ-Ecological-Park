package com.agenthub.chat.agent;

/**
 * 注入到本轮对话的长期记忆，字段与 SSE {@code memory} 事件一致（契约 §11.9）。
 */
public record AgentMemory(String id, String type, String key, String value) {
}
