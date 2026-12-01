package com.agenthub.eval.vo;

import java.util.List;

/**
 * 评测报告 JSON 结构，契约见 05 §12.6 {@code GET /eval/runs/{id}/report?format=json}。
 */
public record EvalReportVO(EvalRunVO run, List<EvalResultVO> results) {
}
