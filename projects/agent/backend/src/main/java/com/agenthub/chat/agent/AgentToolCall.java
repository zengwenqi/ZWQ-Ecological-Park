package com.agenthub.chat.agent;

import java.util.Map;

/**
 * 工具调用开始事件，字段见 05 §11.6。
 */
public record AgentToolCall(
        String callId,
        String tool,
        String server,
        Map<String, Object> arguments,
        long startedAt) {
}
