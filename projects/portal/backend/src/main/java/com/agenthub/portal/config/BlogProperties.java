package com.agenthub.portal.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 博客内容聚合配置，前缀 {@code portal.blog}。
 *
 * @param baseUrl       博客后端地址（服务端调用，不走公网）
 * @param frontendBase  博客前端地址，用于拼接文章链接
 * @param cacheMinutes  聚合结果缓存时长
 */
@ConfigurationProperties(prefix = "portal.blog")
public record BlogProperties(String baseUrl, String frontendBase, int cacheMinutes,
                             int connectTimeoutMs, int readTimeoutMs) {

    public BlogProperties {
        baseUrl = trim(baseUrl, "http://localhost:8090");
        frontendBase = trim(frontendBase, "http://localhost:4324");
        cacheMinutes = cacheMinutes <= 0 ? 5 : cacheMinutes;
        connectTimeoutMs = connectTimeoutMs <= 0 ? 2000 : connectTimeoutMs;
        readTimeoutMs = readTimeoutMs <= 0 ? 3000 : readTimeoutMs;
    }

    private static String trim(String value, String fallback) {
        String text = value == null || value.isBlank() ? fallback : value.trim();
        return text.replaceAll("/+$", "");
    }
}
