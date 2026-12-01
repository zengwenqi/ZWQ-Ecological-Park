package com.agenthub.blog.dto;

import java.time.Instant;

/**
 * 管理会话信息：登录态校验通过后返回给前端展示。
 */
public record AdminSessionView(String username, String role, Instant expiresAt) {
}
