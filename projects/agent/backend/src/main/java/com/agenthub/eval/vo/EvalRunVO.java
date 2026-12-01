package com.agenthub.eval.vo;

import java.util.Map;

/**
 * 评测运行视图，契约见 05 §12.6。
 *
 * <p>{@code metrics} 结构：recall、mrr、faithfulness、relevancy、contextPrecision、
 * emptyRate、citationCoverage、avgFirstTokenMs、totalCost。</p>
 */
public record EvalRunVO(
        String id,
        String datasetId,
        String datasetName,
        String name,
        String status,
        Map<String, Object> metrics,
        int total,
        int succeeded,
        int failed,
        int progress,
        String errorMessage,
        String createdBy,
        String createdByName,
        Long startedAt,
        Long finishedAt,
        long createdAt) {
}
