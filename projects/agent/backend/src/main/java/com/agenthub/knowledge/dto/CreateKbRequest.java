package com.agenthub.knowledge.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/**
 * 创建知识库，见 05 §12.3 {@code POST /knowledge-bases}。
 */
public record CreateKbRequest(
        @NotBlank(message = "名称不能为空")
        @Size(max = 100, message = "名称长度不能超过 100")
        String name,

        @Size(max = 500, message = "描述长度不能超过 500")
        String description,

        @Pattern(regexp = "private|public", message = "可见性仅支持 private 或 public")
        String visibility) {
}
