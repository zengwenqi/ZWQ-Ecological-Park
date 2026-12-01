package com.agenthub.tool.dto;

import com.agenthub.tool.entity.TemplateParam;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.util.List;

/**
 * 新增 MCP 市场模板，管理员维护内置模板目录。
 */
public record CreateMcpTemplateRequest(
        @NotBlank(message = "模板名称不能为空")
        @Size(max = 64, message = "模板名称最长 64 个字符")
        String name,

        @NotBlank(message = "slug 不能为空")
        @Pattern(regexp = "^[a-z][a-z0-9_]{1,31}$", message = "slug 需匹配 ^[a-z][a-z0-9_]{1,31}$")
        String slug,

        @Size(max = 255, message = "简介最长 255 个字符")
        String summary,

        @Size(max = 2048, message = "说明最长 2048 个字符")
        String description,

        @Size(max = 32, message = "分类最长 32 个字符")
        String category,

        @NotBlank(message = "transport 不能为空")
        @Pattern(regexp = "stdio|http", message = "transport 仅支持 stdio 或 http")
        String transport,

        @Size(max = 255, message = "启动命令最长 255 个字符")
        String command,

        List<String> args,

        @Size(max = 512, message = "URL 最长 512 个字符")
        String url,

        List<TemplateParam> params,

        Integer timeoutMs,

        @NotBlank(message = "初始版本不能为空")
        @Size(max = 20, message = "版本号最长 20 个字符")
        String version,

        @Size(max = 255, message = "变更说明最长 255 个字符")
        String changelog,

        Boolean enabled) {
}
