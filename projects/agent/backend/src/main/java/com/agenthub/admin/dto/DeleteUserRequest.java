package com.agenthub.admin.dto;

/**
 * 删除用户，契约见 05 §12.9 {@code DELETE /admin/users/{id}}。
 *
 * <p>{@code confirmUsername} 必须与目标账号用户名完全一致，用于二次确认避免误删。</p>
 */
public record DeleteUserRequest(String confirmUsername) {
}
