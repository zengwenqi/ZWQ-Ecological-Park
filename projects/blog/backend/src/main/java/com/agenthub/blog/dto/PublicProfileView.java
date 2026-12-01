package com.agenthub.blog.dto;

import com.agenthub.blog.entity.BlogUser;
import com.agenthub.blog.service.UserService;
import java.time.LocalDateTime;

/**
 * 公开主页视图：不暴露邮箱与身份中心内部标识。
 */
public record PublicProfileView(
        long id,
        String username,
        String nickname,
        String avatarUrl,
        String role,
        boolean admin,
        LocalDateTime joinedAt,
        boolean self,
        ProfileStats stats) {

    public static PublicProfileView from(BlogUser user, ProfileStats stats, boolean self) {
        return new PublicProfileView(
                user.getId(),
                user.getUsername(),
                user.getNickname(),
                user.getAvatarUrl(),
                user.getRole(),
                UserService.ROLE_ADMIN.equals(user.getRole()),
                user.getCreatedAt(),
                self,
                stats);
    }
}
