package com.agenthub.auth.dto;

/**
 * 刷新结果：新的 Access Token 与轮换后的 Refresh Token。
 *
 * @param expiresIn Access Token 有效期（秒）
 */
public record TokenResponse(String accessToken, String refreshToken, long expiresIn) {
}
