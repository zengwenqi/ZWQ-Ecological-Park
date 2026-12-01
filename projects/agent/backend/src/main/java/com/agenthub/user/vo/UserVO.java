package com.agenthub.user.vo;

/**
 * 用户视图对象，字段与 05 契约 §12.0 一致；时间字段为毫秒时间戳。
 */
public record UserVO(
        String id,
        String username,
        String email,
        String nickname,
        String avatarUrl,
        String role,
        Integer status,
        Integer dailyTokenQuota,
        boolean memoryEnabled,
        String defaultMode,
        Long lastLoginAt,
        Long createdAt) {
}
