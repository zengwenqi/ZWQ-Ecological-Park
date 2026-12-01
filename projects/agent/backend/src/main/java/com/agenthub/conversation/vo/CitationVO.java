package com.agenthub.conversation.vo;

/**
 * 引用视图，字段见 05 §12.0。历史消息不落库标题路径时返回 {@code null}。
 */
public record CitationVO(
        int index,
        String docId,
        String chunkId,
        String parentId,
        String title,
        Integer page,
        double score,
        String snippet,
        String headingPath) {
}
