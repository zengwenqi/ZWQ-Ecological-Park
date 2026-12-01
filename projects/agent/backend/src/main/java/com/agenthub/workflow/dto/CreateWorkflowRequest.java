package com.agenthub.workflow.dto;

import com.fasterxml.jackson.databind.JsonNode;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * 创建工作流，见 05 §12.7 W-02。{@code dag} 为空时创建空 DAG。
 */
public record CreateWorkflowRequest(
        @NotBlank(message = "工作流名称不能为空")
        @Size(max = 100, message = "工作流名称不能超过 100 个字符")
        String name,
        @Size(max = 500, message = "说明不能超过 500 个字符")
        String description,
        JsonNode dag) {
}
