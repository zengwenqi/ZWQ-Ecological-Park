package com.agenthub.eval.vo;

import java.util.List;

/**
 * 评测用例视图，契约见 05 §12.6。
 */
public record CaseVO(
        String id,
        String caseKey,
        String question,
        List<String> kbIds,
        String groundTruth,
        List<String> relevantChunkIds,
        List<String> tags,
        String difficulty) {
}
