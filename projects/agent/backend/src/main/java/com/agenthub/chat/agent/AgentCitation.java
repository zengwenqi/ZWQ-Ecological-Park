package com.agenthub.chat.agent;

/**
 * 引用片段，由智能面检索后回传。
 */
public record AgentCitation(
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
