package com.agenthub.eval.dto;

/**
 * 检索参数，缺省值见 {@link EvalConfigValidator}，契约见 05 §12.6。
 */
public record RetrievalConfig(
        Integer denseTopK,
        Integer sparseTopK,
        Integer rerankTopK,
        Integer rrfK,
        Double rerankMinScore,
        Boolean rerankEnabled) {
}
