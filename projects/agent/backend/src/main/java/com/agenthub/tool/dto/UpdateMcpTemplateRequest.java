package com.agenthub.tool.dto;

import jakarta.validation.constraints.Size;

/**
 * 更新模板元信息（名称、简介、分类、上架状态），不改变版本配置。
 */
public record UpdateMcpTemplateRequest(
        @Size(max = 64, message = "模板名称最长 64 个字符")
        String name,

        @Size(max = 255, message = "简介最长 255 个字符")
        String summary,

        @Size(max = 2048, message = "说明最长 2048 个字符")
        String description,

        @Size(max = 32, message = "分类最长 32 个字符")
        String category,

        Boolean enabled) {
}
