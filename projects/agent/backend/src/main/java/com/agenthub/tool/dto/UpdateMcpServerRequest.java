package com.agenthub.tool.dto;

import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.util.List;
import java.util.Map;

/**
 * 修改 MCP 服务，契约见 05 §12.4 PATCH /mcp/servers/{id}。
 *
 * <p>{@code env}/{@code headers} 传空对象表示清空，不传表示不变；
 * 值仍为 {@code ****} 的键保留原值。</p>
 */
public record UpdateMcpServerRequest(
        @Size(max = 64, message = "服务名称最长 64 个字符")
        String name,

        @Pattern(regexp = "^[a-z][a-z0-9_]{1,31}$", message = "slug 需匹配 ^[a-z][a-z0-9_]{1,31}$")
        String slug,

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
