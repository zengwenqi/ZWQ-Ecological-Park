package com.agenthub.auth.vo;

import java.util.List;

/**
 * 创建访问令牌的响应，{@code token} 为明文且仅返回这一次。
 */
public record CreatedAccessTokenVO(
        String id,
        String name,
        String prefix,
        List<String> scopes,
        List<String> allowedCidrs,
        int rateLimitPerMin,
        String token,
        Long expiresAt,
        Long createdAt) {
}
