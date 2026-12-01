package com.agenthub.knowledge.vo;

import java.util.List;

/**
 * 召回调试结果，字段见 05 §12.3；Mock 模式下由本地关键词打分模拟，接入智能面后替换为 I-07。
 */
public record RetrievalDebugVO(
        String rewritten,
        List<DenseHit> dense,
        List<SparseHit> sparse,
        List<FusedHit> fused,
        List<RerankHit> reranked,
        Timings timings,
        List<String> degraded) {

    public record DenseHit(String chunkId, String docId, double score, String snippet) {
    }

    public record SparseHit(String chunkId, String docId, double score, String snippet) {
    }

    public record FusedHit(String chunkId, double rrf, int denseRank, int sparseRank) {
    }

    public record RerankHit(String chunkId, double score, String snippet, String title, Integer page) {
    }

    public record Timings(long rewrite, long dense, long sparse, long fusion, long rerank, long pack) {
    }
}
