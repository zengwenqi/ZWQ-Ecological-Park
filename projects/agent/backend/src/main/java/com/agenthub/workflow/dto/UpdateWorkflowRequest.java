package com.agenthub.workflow.dto;

import com.fasterxml.jackson.databind.JsonNode;
import jakarta.validation.constraints.NotNull;

/**
 * 保存 DAG，见 05 §12.7 W-04。{@code version} 用于乐观锁，不一致返回 70008。
 */
public record UpdateWorkflowRequest(@NotNull(message = "版本号不能为空") Integer version, JsonNode dag) {
}
