package com.agenthub.workflow.dto;

import com.fasterxml.jackson.databind.JsonNode;

/**
 * 校验 DAG，见 05 §12.7 W-07；{@code dag} 为空时校验已保存的定义。
 */
public record ValidateWorkflowRequest(JsonNode dag) {
}
