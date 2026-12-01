package com.agenthub.workflow.dto;

/**
 * 从失败节点重跑，见 05 §12.7 W-12。
 */
public record RerunWorkflowRequest(String fromNodeId) {
}
