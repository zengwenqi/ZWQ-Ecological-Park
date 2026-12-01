package com.agenthub.tool.service;

import com.agenthub.common.error.BusinessException;
import com.agenthub.common.error.ErrorCode;

import java.net.URI;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * MCP 配置与地址安全策略，对应契约 40003/40009。
 *
 * <p>SSRF 校验拒绝非 http/https、缺少 host 以及云元数据地址；本地回环与内网地址
 * 在本地开发（{@code mock-enabled}）下保留可用，便于注册本机 Mock 服务。</p>
 */
public final class McpPolicy {

    private static final Pattern SLUG = Pattern.compile("^[a-z][a-z0-9_]{1,31}$");

    /** 云厂商元数据地址，任何情况下都不允许访问 */
    private static final Set<String> BLOCKED_HOSTS = Set.of(
            "169.254.169.254", "metadata.google.internal", "100.100.100.200");

    private McpPolicy() {
    }

    public static boolean isValidSlug(String slug) {
        return slug != null && SLUG.matcher(slug).matches();
    }

    /**
     * 校验 transport 与必填字段，不合法时按 40009 拒绝。
     */
    public static void validateConfig(String transport, String command, String url) {
        if ("stdio".equals(transport)) {
            if (command == null || command.isBlank()) {
                throw new BusinessException(ErrorCode.MCP_CONFIG_INVALID, "stdio 服务必须提供启动命令");
            }
            return;
        }
        if ("http".equals(transport)) {
            if (url == null || url.isBlank()) {
                throw new BusinessException(ErrorCode.MCP_CONFIG_INVALID, "http 服务必须提供 URL");
            }
            if (!isSafeUrl(url)) {
                throw new BusinessException(ErrorCode.TOOL_URL_UNSAFE);
            }
            return;
        }
        throw new BusinessException(ErrorCode.MCP_CONFIG_INVALID, "transport 仅支持 stdio 或 http");
    }

    /**
     * 地址安全校验：仅 http/https、必须带 host，且不能指向云元数据地址。
     */
    public static boolean isSafeUrl(String url) {
        URI uri;
        try {
            uri = new URI(url);
        } catch (Exception ex) {
            return false;
        }
        String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
        if (!"http".equals(scheme) && !"https".equals(scheme)) {
            return false;
        }
        String host = uri.getHost();
        if (host == null || host.isBlank()) {
            return false;
        }
        return !BLOCKED_HOSTS.contains(host.toLowerCase(Locale.ROOT));
    }
}
