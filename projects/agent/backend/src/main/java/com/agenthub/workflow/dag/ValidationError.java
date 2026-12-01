package com.agenthub.workflow.dag;

/**
 * 校验结果，{@code rule} 为 04 §11.3 的规则编号。
 */
public record ValidationError(String rule, String nodeId, String message) {
}
