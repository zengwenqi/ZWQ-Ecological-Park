package com.agenthub.chat.agent;

/**
 * 传给智能面的历史消息，用于多轮上下文拼装。
 */
public record AgentHistoryMessage(String role, String content) {
}
