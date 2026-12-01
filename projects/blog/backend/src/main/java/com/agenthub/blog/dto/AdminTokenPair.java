package com.agenthub.blog.dto;

import java.time.Instant;

/**
 * 续期结果：新的 Access / Refresh Token 与管理员身份。
 */
public record AdminTokenPair(String accessToken,
                             String refreshToken,
                             long expiresIn,
                             String username,
                             Instant expiresAt) {
}
