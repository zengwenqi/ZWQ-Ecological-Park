package com.agenthub.chat.agent;

/**
 * 意图路由客户端。实现方负责调用 Python 智能面，失败时抛出异常由调用方兜底。
 */
public interface AgentRouteClient {

    AgentRouteDecision decide(AgentRouteQuery query);
}
