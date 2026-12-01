package com.agenthub.sso.storage;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 头像等用户媒体的对象存储配置，前缀 {@code sso.storage}。
 *
 * <p>与 Agent、博客共用同一个 MinIO 实例，桶按服务独立（sso-media），
 * 互相之间看不到对方对象；对外只暴露本服务的读取地址。</p>
 */
@ConfigurationProperties(prefix = "sso.storage")
public record SsoStorageProperties(String endpoint,
                                   String accessKey,
                                   String secretKey,
                                   String bucket,
                                   String publicBase,
                                   Long maxBytes) {

    public SsoStorageProperties {
        endpoint = blank(endpoint) ? "http://localhost:9005" : endpoint.trim();
        accessKey = blank(accessKey) ? "zengwenqi" : accessKey.trim();
        secretKey = blank(secretKey) ? "zengwenqi" : secretKey.trim();
        bucket = blank(bucket) ? "sso-media" : bucket.trim();
        publicBase = publicBase == null ? "" : publicBase.trim().replaceAll("/+$", "");
        maxBytes = maxBytes == null || maxBytes <= 0 ? 2L * 1024 * 1024 : maxBytes;
    }

    private static boolean blank(String value) {
        return value == null || value.isBlank();
    }
}
