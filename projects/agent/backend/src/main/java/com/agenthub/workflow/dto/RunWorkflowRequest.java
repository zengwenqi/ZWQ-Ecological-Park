package com.agenthub.workflow.dto;

import java.util.Map;

/**
 * 运行工作流，见 05 §12.7 W-08。{@code version} 与当前定义不一致返回 70013。
 */
public record RunWorkflowRequest(Map<String, Object> inputs, Integer version) {
}
