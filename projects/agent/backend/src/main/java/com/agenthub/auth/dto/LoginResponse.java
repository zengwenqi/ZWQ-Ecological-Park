package com.agenthub.auth.dto;

import com.agenthub.user.vo.UserVO;

/**
 * @param expiresIn Access Token 有效期（秒）
 * @param challengeId 新设备挑战 ID：非空表示本次登录需先通过邮箱验证码，此时尚未签发任何令牌
 * @param maskedEmail 脱敏邮箱：随挑战返回，提示用户验证码发送目标
 */
public record LoginResponse(String accessToken, String refreshToken, long expiresIn, UserVO user,
                            String challengeId, String maskedEmail) {

    /** 正常登录：直接签发令牌 */
    public static LoginResponse session(String accessToken, String refreshToken, long expiresIn, UserVO user) {
        return new LoginResponse(accessToken, refreshToken, expiresIn, user, null, null);
    }

    /** 新设备挑战：只返回挑战上下文，令牌在验证通过后签发 */
    public static LoginResponse challenge(String challengeId, String maskedEmail) {
        return new LoginResponse(null, null, 0, null, challengeId, maskedEmail);
    }
}
