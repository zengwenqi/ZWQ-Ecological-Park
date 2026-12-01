package com.agenthub.chat.agent;

/**
 * 智能面意图路由调用失败。{@code ChatStreamService} 捕获后回退本地规则，不中断对话。
 */
public class AgentRouteException extends RuntimeException {

    public AgentRouteException(String message) {
        super(message);
    }

    public AgentRouteException(String message, Throwable cause) {
        super(message, cause);
    }
}
