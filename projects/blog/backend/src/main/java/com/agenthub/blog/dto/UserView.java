package com.agenthub.blog.dto;

import com.agenthub.blog.entity.BlogUser;
import com.agenthub.blog.service.UserService;

/**
 * 博客侧展示的用户信息，不含邮箱等隐私字段。
 */
public record UserView(
        Long id,
        String username,
        String nickname,
        String avatarUrl,
        String role,
        boolean admin) {

    public static UserView from(BlogUser user) {
        if (user == null) {
            return null;
        }
        return new UserView(
                user.getId(),
                user.getUsername(),
                user.getNickname(),
                user.getAvatarUrl(),
                user.getRole(),
                UserService.ROLE_ADMIN.equals(user.getRole()));
    }
}
