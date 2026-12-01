package com.agenthub.auth.vo;

import java.util.List;

/**
 * 访问令牌列表项，不包含任何可用于鉴权的信息。
 */
public record AccessTokenVO(
        String id,
        String name,
        String prefix,
        List<String> scopes,
        List<String> allowedCidrs,
        int rateLimitPerMin,
        Long expiresAt,
        Long lastUsedAt,
        Long createdAt,
        boolean expired) {
}
