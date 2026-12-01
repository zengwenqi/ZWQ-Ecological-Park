package com.agenthub.blog.dto;

import jakarta.validation.constraints.NotBlank;

/**
 * 站长审核续期请求：Agent 的 refresh token 原文。
 */
public record AdminTokenRequest(
        @NotBlank(message = "refreshToken 不能为空")
        String refreshToken) {
}
