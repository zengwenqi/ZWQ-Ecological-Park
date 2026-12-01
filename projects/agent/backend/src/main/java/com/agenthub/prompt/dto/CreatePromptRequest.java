package com.agenthub.prompt.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.util.Map;

/**
 * 新建 Prompt 模板键，同时创建首个草稿版本。
 */
public record CreatePromptRequest(
        @NotBlank(message = "模板键不能为空")
        @Size(max = 64, message = "模板键长度不能超过 64")
        @Pattern(regexp = "^[a-z][a-z0-9._-]{2,63}$",
                message = "模板键需以小写字母开头，仅含小写字母、数字、点、下划线或短横线")
        String key,

        @Size(max = 100, message = "名称长度不能超过 100")
        String name,

        @Size(max = 255, message = "用途说明长度不能超过 255")
        String description,

        String content,

        Map<String, Object> variables,

        @Size(max = 255, message = "变更说明长度不能超过 255")
        String changeNote) {
}
