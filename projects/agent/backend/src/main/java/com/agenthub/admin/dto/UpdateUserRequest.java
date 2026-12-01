package com.agenthub.admin.dto;

/**
 * 更新用户状态、配额与角色，契约见 05 §12.9 {@code PATCH /admin/users/{id}}。
 *
 * <p>{@code role} 为角色编码（user / admin），为空表示不修改。</p>
 */
public record UpdateUserRequest(Integer status, Integer dailyTokenQuota, String role) {
}
