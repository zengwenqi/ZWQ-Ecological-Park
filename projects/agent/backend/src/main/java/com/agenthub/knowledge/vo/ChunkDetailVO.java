package com.agenthub.knowledge.vo;

/**
 * 切片详情，供对话引用角标「查看原文」定位使用。
 *
 * @param parent   父块，子块才有
 * @param previous 同文档上一个同级切片
 * @param next     同文档下一个同级切片
 */
public record ChunkDetailVO(
        String chunkId,
        String docId,
        String docName,
        String kbId,
        String kbName,
        int level,
        int seq,
        String content,
        int tokenCount,
        Integer pageStart,
        Integer pageEnd,
        String headingPath,
        boolean enabled,
        ChunkVO parent,
        ChunkVO previous,
        ChunkVO next) {
}
