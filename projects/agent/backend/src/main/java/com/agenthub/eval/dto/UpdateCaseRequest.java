package com.agenthub.eval.dto;

import java.util.List;

/**
 * 修改单条用例，契约见 05 §12.6 {@code PUT /eval/cases/{id}}。
 */
public record UpdateCaseRequest(
        String caseKey,
        String question,
        List<String> kbIds,
        String groundTruth,
        List<String> relevantChunkIds,
        List<String> tags,
        String difficulty) {
}
