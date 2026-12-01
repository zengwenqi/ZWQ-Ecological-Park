package com.agenthub.workflow.vo;

import java.util.Map;

/**
 * 工作流视图，列表接口不返回 {@code dag}，见 05 §11 的 WorkflowVO。
 */
public record WorkflowVO(
        String id,
        String name,
        String description,
        Map<String, Object> dag,
        int version,
        String status,
        long nodeCount,
        Long publishedAt,
        long createdAt,
        long updatedAt) {
}
