package com.agenthub.blog.dto;

import com.agenthub.blog.entity.BlogUser;
import com.agenthub.blog.service.UserService;
import java.time.LocalDateTime;

/**
 * 本人可见的档案：比公开视图多邮箱、登录时间与身份中心绑定状态。
 */
public record ProfileView(
        long id,
        String username,
        String nickname,
        String avatarUrl,
        String role,
        boolean admin,
        String email,
        boolean ssoBound,
        LocalDateTime joinedAt,
        LocalDateTime lastLoginAt,
        ProfileStats stats) {

    public static ProfileView from(BlogUser user, ProfileStats stats) {
        return new ProfileView(
                user.getId(),
                user.getUsername(),
                user.getNickname(),
                user.getAvatarUrl(),
                user.getRole(),
                UserService.ROLE_ADMIN.equals(user.getRole()),
                user.getEmail(),
                user.getSsoSub() != null && !user.getSsoSub().isBlank(),
                user.getCreatedAt(),
                user.getLastLoginAt(),
                stats);
    }
}
