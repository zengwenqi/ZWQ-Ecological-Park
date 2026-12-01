package com.agenthub.chat.agent;

/**
 * 单轮用量。
 */
public record AgentUsage(int inputTokens, int outputTokens) {
}
