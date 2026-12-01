package com.agenthub.chat.stream;

import com.fasterxml.jackson.annotation.JsonInclude;

/**
 * SSE 事件载荷，字段与 05 §11 一一对应。
 *
 * <p>显式 {@link JsonInclude.Include#ALWAYS}：契约要求 {@code runId}、{@code messageId} 等字段
 * 即使为 null 也出现在帧中，避免前端按字段是否存在做分支。</p>
 */
public final class SsePayloads {

    private SsePayloads() {
    }

    @JsonInclude(JsonInclude.Include.ALWAYS)
    public record Start(
            String requestId,
            String messageId,
            String conversationId,
            String runId,
            String route,
            String mode,
            String model,
            long startedAt) {
    }

    public record Route(String route, String reason, double confidence) {
    }

    /**
     * 文本增量。reasoning=true 表示该片段属于思考过程，前端单独折叠展示，不拼入回答正文。
     */
    public record Token(String delta, boolean reasoning) {

        public Token(String delta) {
            this(delta, false);
        }
    }

    public record ToolCall(
            String callId,
            String tool,
            String server,
            java.util.Map<String, Object> arguments,
            long startedAt) {
    }

    public record ToolResult(
            String callId,
            String tool,
            String status,
            int durationMs,
            String summary,
            boolean truncated,
            String errorCode) {
    }

    public record Citation(
            int index,
            String docId,
            String chunkId,
            String parentId,
            String title,
            Integer page,
            double score,
            String snippet,
            String headingPath) {
    }

    public record Usage(int inputTokens, int outputTokens, double cost) {
    }

    /**
     * 记忆注入事件，契约 §11.9：仅在注入时发送，最多 5 条，单条 value ≤ 120 字符。
     */
    public record Memory(java.util.List<MemoryItem> items) {
    }

    public record MemoryItem(String id, String type, String key, String value) {
    }

    /**
     * 工作空间文件变更摘要：前端据此展开看板并刷新待确认列表，不包含文件内容。
     */
    public record WorkspaceChange(String changeId, String conversationId, String op, String path,
                                  String status, int additions, int deletions, boolean revertible) {
    }

    public record Error(int code, String message, boolean retryable) {
    }

    @JsonInclude(JsonInclude.Include.ALWAYS)
    public record Done(
            String finishReason,
            long durationMs,
            String messageId,
            int inputTokens,
            int outputTokens) {
    }
}
