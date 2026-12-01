package com.agenthub.chat.agent;

/**
 * 意图路由结果。
 *
 * @param route      快路径或深路径
 * @param reason     判定原因，用于 SSE route 事件与排查
 * @param confidence 置信度
 * @param cacheHit   是否命中智能面缓存（含 Redis 二级缓存）
 * @param latencyMs  智能面侧耗时
 */
public record AgentRouteDecision(String route,
                                 String reason,
                                 double confidence,
                                 boolean cacheHit,
                                 int latencyMs) {
}
