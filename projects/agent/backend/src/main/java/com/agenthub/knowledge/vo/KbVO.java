package com.agenthub.knowledge.vo;

/**
 * 知识库视图，字段见 05 §12.0 {@code KbVO}。
 */
public record KbVO(
        String id,
        String name,
        String description,
        String visibility,
        String kind,
        String ownerId,
        String ownerName,
        int indexVersion,
        String status,
        int docCount,
        int chunkCount,
        long createdAt,
        long updatedAt) {
}
