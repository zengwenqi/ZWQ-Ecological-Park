package com.agenthub.auth.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * 新设备登录挑战验证：登录环境在挑战创建时已由服务端冻结，
 * 前端只需提交挑战 ID 与邮箱验证码。
 */
public record LoginVerifyRequest(
        @NotBlank(message = "验证凭据不能为空")
        @Size(max = 64, message = "验证凭据长度不能超过 64")
        String challengeId,

        @NotBlank(message = "验证码不能为空")
        @Size(min = 4, max = 12, message = "验证码长度不正确")
        String code) {
}
