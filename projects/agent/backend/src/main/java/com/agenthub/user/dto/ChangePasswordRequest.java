package com.agenthub.user.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * 修改密码请求（契约 §12.1）。
 */
public record ChangePasswordRequest(
        @NotBlank(message = "原密码不能为空")
        @Size(max = 8192, message = "原密码长度不合法（前端 RSA 密文按分段上限放宽）") String oldPassword,
        @NotBlank(message = "新密码不能为空")
        @Size(min = 8, max = 8192, message = "新密码长度不合法（前端 RSA 密文按分段上限放宽）") String newPassword) {
}
