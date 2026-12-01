package com.agenthub.eval.vo;

/**
 * 单用例评测结果视图，契约见 05 §12.6。
 */
public record EvalResultVO(
        String caseId,
        String caseKey,
        String question,
        String status,
        Double recall,
        Double mrr,
        Double faithfulness,
        Double relevancy,
        Double contextPrecision,
        int latencyMs,
        int tokensIn,
        int tokensOut,
        String answer,
        String errorCode,
        boolean judgeFailed) {
}
