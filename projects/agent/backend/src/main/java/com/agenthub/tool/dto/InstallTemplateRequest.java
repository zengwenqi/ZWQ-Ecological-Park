package com.agenthub.tool.dto;

import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.util.Map;

/**
 * 从市场模板安装服务实例；名称、slug、参数可覆盖模板默认值。
 */
public record InstallTemplateRequest(
        @Size(max = 64, message = "服务名称最长 64 个字符")
        String name,

        @Pattern(regexp = "^[a-z][a-z0-9_]{1,31}$", message = "slug 需匹配 ^[a-z][a-z0-9_]{1,31}$")
        String slug,

        Map<String, String> env,

        Map<String, String> headers,

        Boolean enabled) {
}
