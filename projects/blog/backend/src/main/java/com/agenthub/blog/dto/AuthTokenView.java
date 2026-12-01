package com.agenthub.blog.dto;

/**
 * 登录/续期结果。challengeId 非空时表示还需提交邮箱验证码，此时 token 为 null。
 */
public record AuthTokenView(
        String accessToken,
        String refreshToken,
        long expiresIn,
        UserView user,
        String challengeId,
        String maskedEmail) {
}
