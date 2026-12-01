package com.agenthub.eval.vo;

/**
 * 单指标对比结果，契约见 05 §12.6 {@code GET /eval/compare}。
 */
public record MetricCompareVO(
        String name,
        double base,
        double target,
        double delta,
        double ciLow,
        double ciHigh,
        boolean significant) {
}
