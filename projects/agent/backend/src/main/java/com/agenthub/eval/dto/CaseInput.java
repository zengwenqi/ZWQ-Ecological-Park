package com.agenthub.eval.dto;

import java.util.List;

/**
 * 单条评测用例入参，{@code caseKey} 缺省由服务端生成。
 */
public record CaseInput(
        String caseKey,
        String question,
        List<String> kbIds,
        String groundTruth,
        List<String> relevantChunkIds,
        List<String> tags,
        String difficulty) {
}
