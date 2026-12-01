package com.agenthub.admin.dto;

/**
 * 管理员重置用户密码，契约见 05 §12.9 {@code POST /admin/users/{id}/reset-password}。
 */
public record ResetPasswordRequest(String newPassword) {
}
