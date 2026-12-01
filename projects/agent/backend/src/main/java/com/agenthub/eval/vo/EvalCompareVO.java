package com.agenthub.eval.vo;

import java.util.List;

/**
 * 运行对比响应，契约见 05 §12.6 {@code GET /eval/compare}。
 */
public record EvalCompareVO(List<MetricCompareVO> metrics, List<ChangedCaseVO> changedCases) {
}
