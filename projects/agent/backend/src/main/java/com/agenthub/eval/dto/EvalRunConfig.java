package com.agenthub.eval.dto;

import java.util.List;
import java.util.Map;

/**
 * 评测运行配置快照，契约见 05 §12.6 {@code POST /eval/runs}。
 */
public record EvalRunConfig(
        List<String> kbIds,
        RetrievalConfig retrieval,
        Map<String, Integer> promptVersions,
        String model,
        String judgeModel,
        Integer concurrency,
        Integer seed,
        Integer maxTokens) {
}
