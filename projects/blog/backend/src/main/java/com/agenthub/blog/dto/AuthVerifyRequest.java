package com.agenthub.blog.dto;

import jakarta.validation.constraints.NotBlank;

/**
 * 新设备邮箱验证码校验。
 */
public record AuthVerifyRequest(
        @NotBlank(message = "缺少验证标识")
        String challengeId,

        @NotBlank(message = "请输入邮箱验证码")
        String code) {
}
