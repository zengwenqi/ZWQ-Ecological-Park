package com.agenthub.tool.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.util.List;
import java.util.Map;

/**
 * 注册 MCP 服务，契约见 05 §12.4 POST /mcp/servers。
 */
public record CreateMcpServerRequest(
        @NotBlank(message = "服务名称不能为空")
        @Size(max = 64, message = "服务名称最长 64 个字符")
        String name,

        @NotBlank(message = "slug 不能为空")
        @Pattern(regexp = "^[a-z][a-z0-9_]{1,31}$", message = "slug 需匹配 ^[a-z][a-z0-9_]{1,31}$")
        String slug,

        @NotBlank(message = "transport 不能为空")
        @Pattern(regexp = "stdio|http", message = "transport 仅支持 stdio 或 http")
        String transport,

        @Size(max = 255, message = "启动命令最长 255 个字符")
        String command,

        List<String> args,

        Map<String, String> env,

        @Size(max = 512, message = "URL 最长 512 个字符")
        String url,

        Map<String, String> headers,

        Integer timeoutMs,

        Boolean enabled) {
}
