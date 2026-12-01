package com.agenthub.auth.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * 忘记密码：使用一次性令牌设置新密码。
 */
public record ResetPasswordRequest(
        @NotBlank(message = "重置令牌不能为空")
        @Size(max = 128, message = "重置令牌长度不能超过 128")
        String token,

        @NotBlank(message = "新密码不能为空")
        @Size(min = 8, max = 8192, message = "密码长度需为 8-64 位（前端 RSA 密文按分段上限放宽）")
        String newPassword) {
}
