package com.agenthub.chat.agent;

import java.util.List;

/**
 * 上游流事件接收器。实现方负责把事件写回 SSE，调用可能抛出运行时异常以中止上游生成。
 */
public interface AgentEventSink {

    void onToken(String delta);

    /**
     * 思考过程增量。默认退回普通 token，未适配的调用方行为保持不变。
     */
    default void onToken(String delta, boolean reasoning) {
        onToken(delta);
    }

    default void onCitation(AgentCitation citation) {
    }

    default void onToolCall(AgentToolCall call) {
    }

    default void onToolResult(AgentToolResult result) {
    }

    /**
     * 工作空间写/删执行完成后回传净变更摘要，前端刷新右侧看板。
     */
    default void onWorkspaceChange(AgentWorkspaceChange change) {
    }

    default void onUsage(int inputTokens, int outputTokens) {
    }

    /**
     * 上游回传实际注入的记忆。控制面已本地注入并发送时不再重复发送。
     */
    default void onMemory(List<AgentMemory> memories) {
    }
}
