package com.agenthub.eval.dto;

/**
 * 运行前消耗预估请求，契约见 05 §12.6 {@code POST /eval/runs/estimate}。
 */
public record EvalEstimateRequest(String datasetId, EvalRunConfig config) {
}
