package com.agenthub.eval.vo;

/**
 * 评测数据集视图，契约见 05 §12.6。
 */
public record DatasetVO(
        String id,
        String name,
        String description,
        String ownerId,
        String visibility,
        int caseCount,
        long createdAt,
        long updatedAt) {
}
