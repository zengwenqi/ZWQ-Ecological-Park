package com.agenthub.eval.vo;

/**
 * 运行前消耗预估结果：每条用例按 1 次生成 + 1 次评判估算。
 */
public record EvalEstimateVO(
        int caseCount,
        int estimatedCalls,
        long estimatedTokens,
        int maxTokens) {
}
