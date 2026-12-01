package com.agenthub.chat.agent;

/**
 * 智能面流式客户端。Java 控制面负责鉴权、落库与事件转发，生成细节由实现方负责。
 */
public interface AgentStreamClient {

    /**
     * 同步阻塞地消费上游流，通过 {@code sink} 回传增量。
     *
     * @return 本轮用量；实现方无法统计时返回 {@code null}，由控制面估算
     */
    AgentUsage stream(AgentStreamRequest request, AgentEventSink sink);
}
