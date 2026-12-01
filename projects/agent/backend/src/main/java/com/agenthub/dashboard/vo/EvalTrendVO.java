package com.agenthub.dashboard.vo;

import java.util.List;
import java.util.Map;

/**
 * 评测趋势，契约见 05 §12.8 {@code GET /dashboard/eval-trend}。
 */
public record EvalTrendVO(List<EvalTrendItemVO> items) {

    public record EvalTrendItemVO(
            String runId,
            String name,
            long createdAt,
            Map<String, Object> metrics) {
    }
}
