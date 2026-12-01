package com.agenthub.workflow.vo;

/**
 * 节点运行视图，见 05 §11 的 NodeRunVO。
 */
public record NodeRunVO(
        String nodeKey,
        int attempt,
        String status,
        String inputDigest,
        String outputDigest,
        String inputJson,
        String outputJson,
        int tokensIn,
        int tokensOut,
        int durationMs,
        String errorCode,
        String errorMessage,
        Long startedAt,
        Long finishedAt) {
}
