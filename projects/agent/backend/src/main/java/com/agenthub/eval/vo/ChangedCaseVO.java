package com.agenthub.eval.vo;

/**
 * 用例级对比结果，{@code change} 取 improved/regressed/unchanged。
 */
public record ChangedCaseVO(
        String caseId,
        String caseKey,
        double recallDelta,
        double faithfulnessDelta,
        String change) {
}
