package com.agenthub.knowledge.vo;

/**
 * 切片视图，字段见 05 §12.0 {@code ChunkVO}。
 */
public record ChunkVO(
        String chunkId,
        String parentId,
        int level,
        int seq,
        String content,
        int tokenCount,
        Integer pageStart,
        Integer pageEnd,
        String headingPath,
        boolean enabled) {
}
