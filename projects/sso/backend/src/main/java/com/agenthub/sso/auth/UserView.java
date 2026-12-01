package com.agenthub.sso.auth;

import com.agenthub.sso.user.SsoUser;

import java.time.LocalDateTime;

/** 前端可见的身份信息；不含密码摘要、状态位等内部字段 */
public record UserView(String id,
                       String username,
                       String nickname,
                       String email,
                       String avatarUrl,
                       String role,
                       LocalDateTime createdAt,
                       LocalDateTime lastLoginAt) {

    public static UserView of(SsoUser user) {
        if (user == null) {
            return null;
        }
        return new UserView(user.getId(), user.getUsername(), user.displayName(), user.getEmail(),
                user.getAvatarUrl() == null ? "" : user.getAvatarUrl(), user.getRole(),
                user.getCreatedAt(), user.getLastLoginAt());
    }
}
