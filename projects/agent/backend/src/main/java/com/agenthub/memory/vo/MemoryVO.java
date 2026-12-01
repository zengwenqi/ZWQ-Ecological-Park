package com.agenthub.memory.vo;

/**
 * 记忆视图，契约见 05 §12.0 MemoryVO。
 */
public record MemoryVO(
        String id,
        String type,
        String key,
        String value,
        double confidence,
        String status,
        Long lastHitAt,
        long createdAt,
        long updatedAt) {
}
