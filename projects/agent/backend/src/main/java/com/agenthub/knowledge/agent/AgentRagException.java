package com.agenthub.knowledge.agent;

/**
 * 智能面 RAG 调用失败；调用方应降级到本地模拟链路。
 */
public class AgentRagException extends RuntimeException {

    public AgentRagException(String message) {
        super(message);
    }

    public AgentRagException(String message, Throwable cause) {
        super(message, cause);
    }
}
