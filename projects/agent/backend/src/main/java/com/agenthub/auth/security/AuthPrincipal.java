package com.agenthub.auth.security;

import java.time.Instant;

/**
 * 已认证请求的主体信息，由 {@code JwtAuthFilter} 放入 SecurityContext。
 *
 * <p>{@code sessionId}/{@code deviceType} 仅 JWT 登录携带（单会话互踢用），
 * 个人访问令牌两字段均为 {@code null}，不参与会话清理。</p>
 */
public record AuthPrincipal(String userId, String username, String role, String jti, Instant expiresAt,
                            String sessionId, String deviceType) {
}
