package com.agenthub.auth.vo;

/**
 * 令牌调用记录视图，时间均为毫秒时间戳。
 */
public record AccessTokenUsageVO(
        String id,
        String method,
        String path,
        int status,
        Long createdAt) {
}
