package com.agenthub.chat.agent;

/**
 * 意图路由请求，对应 Python 智能面 {@code POST /internal/v1/route}。
 *
 * @param question         用户问题
 * @param hasKbSelection   是否显式选择知识库
 * @param attachmentCount  本轮附件数量
 * @param allowedToolCount 当前可用工具数（启用服务上已授权的工具），为 0 时智能面不判 tool_task
 * @param traceId          链路 ID，透传给智能面
 */
public record AgentRouteQuery(String question,
                              boolean hasKbSelection,
                              int attachmentCount,
                              int allowedToolCount,
                              String traceId) {
}
