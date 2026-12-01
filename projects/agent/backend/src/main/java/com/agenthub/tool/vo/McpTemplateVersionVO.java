package com.agenthub.tool.vo;

/**
 * 模板版本历史条目。
 */
public record McpTemplateVersionVO(
        String version,
        String transport,
        String command,
        java.util.List<String> args,
        String url,
        java.util.List<com.agenthub.tool.entity.TemplateParam> params,
        int timeoutMs,
        String changelog,
        long createdAt) {
}
