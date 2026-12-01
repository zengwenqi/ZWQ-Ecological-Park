package com.agenthub.workflow.vo;

import java.util.Map;

/**
 * 工作流运行视图，见 05 §11 的 WorkflowRunVO。
 */
public record WorkflowRunVO(
        String id,
        String workflowId,
        int workflowVersion,
        String status,
        Map<String, Object> inputs,
        Map<String, Object> outputs,
        String errorCode,
        String errorMessage,
        int durationMs,
        Long startedAt,
        Long finishedAt,
        long createdAt) {
}
