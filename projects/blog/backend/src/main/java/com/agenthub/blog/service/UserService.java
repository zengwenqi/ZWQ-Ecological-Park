package com.agenthub.blog.service;

import com.agenthub.blog.entity.BlogUser;
import com.agenthub.blog.mapper.BlogUserMapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import java.time.LocalDateTime;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * 用户镜像维护：身份由 Agent 身份中心签发，博客侧只做只读同步。
 */
@Service
public class UserService {

    public static final String ROLE_ADMIN = "admin";
    public static final String ROLE_USER = "user";

    private static final Logger log = LoggerFactory.getLogger(UserService.class);

    private final BlogUserMapper mapper;

    public UserService(BlogUserMapper mapper) {
        this.mapper = mapper;
    }

    /**
     * 从 access token 解析出的最小信息同步用户，缺失昵称时退回登录名。
     */
    public BlogUser syncToken(String userId, String username, String role) {
        Long id = parseId(userId);
        if (id == null) {
            log.warn("无法解析 Agent 用户 ID：{}", userId);
            return null;
        }
        String safeRole = ROLE_ADMIN.equals(role) ? ROLE_ADMIN : ROLE_USER;
        String safeName = username == null ? "" : username;
        LocalDateTime now = LocalDateTime.now();

        BlogUser existing = mapper.selectById(id);
        if (existing == null) {
            BlogUser user = new BlogUser();
            user.setId(id);
            user.setUsername(safeName);
            user.setNickname(safeName);
            user.setRole(safeRole);
            user.setLastLoginAt(now);
            mapper.insert(user);
            return user;
        }
        existing.setUsername(safeName);
        existing.setRole(safeRole);
        existing.setLastLoginAt(now);
        mapper.updateById(existing);
        return existing;
    }

    /**
     * 用 Agent /auth/me 的完整资料刷新镜像，补全昵称、头像与邮箱。
     */
    public BlogUser syncProfile(Long id,
                                String username,
                                String nickname,
                                String email,
                                String avatarUrl,
                                String role) {
        BlogUser existing = mapper.selectById(id);
        if (existing == null) {
            return syncToken(String.valueOf(id), username, role);
        }
        if (username != null && !username.isBlank()) {
            existing.setUsername(username);
        }
        if (nickname != null && !nickname.isBlank()) {
            existing.setNickname(nickname);
        }
        if (email != null && !email.isBlank()) {
            existing.setEmail(email);
        }
        if (avatarUrl != null && !avatarUrl.isBlank()) {
            existing.setAvatarUrl(avatarUrl);
        }
        if (role != null && !role.isBlank()) {
            existing.setRole(ROLE_ADMIN.equals(role) ? ROLE_ADMIN : ROLE_USER);
        }
        mapper.updateById(existing);
        return existing;
    }

    public BlogUser find(Long id) {
        return id == null ? null : mapper.selectById(id);
    }

    /**
     * 统一身份回调后的镜像同步：以 OIDC sub 为主键映射。
     *
     * <p>首次登录先按 sub 找；找不到再按用户名认领历史账号（例如 dev-admin → admin），
     * 避免统一身份上线后老文章突然失去作者。都没有才新建本地账号。</p>
     */
    public BlogUser syncSso(String sub, String username, String nickname, String email,
                            String avatarUrl, String role) {
        if (sub == null || sub.isBlank()) {
            throw new IllegalArgumentException("OIDC sub 不能为空");
        }
        String safeUsername = username == null ? "" : username.trim();
        String safeRole = ROLE_ADMIN.equals(role) ? ROLE_ADMIN : ROLE_USER;
        LocalDateTime now = LocalDateTime.now();

        BlogUser existing = mapper.selectOne(com.baomidou.mybatisplus.core.toolkit.Wrappers
                .<BlogUser>lambdaQuery().eq(BlogUser::getSsoSub, sub).last("limit 1"));
        if (existing == null && !safeUsername.isBlank()) {
            existing = mapper.selectOne(com.baomidou.mybatisplus.core.toolkit.Wrappers
                    .<BlogUser>lambdaQuery().isNull(BlogUser::getSsoSub)
                    .eq(BlogUser::getUsername, safeUsername).last("limit 1"));
        }

        if (existing == null) {
            BlogUser user = new BlogUser();
            user.setSsoSub(sub);
            user.setUsername(safeUsername);
            user.setNickname(safeNickname(nickname, safeUsername));
            user.setEmail(email == null ? "" : email);
            user.setAvatarUrl(avatarUrl == null ? "" : avatarUrl);
            user.setRole(safeRole);
            user.setLastLoginAt(now);
            mapper.insert(user);
            log.info("统一身份首次登录，已建立博客镜像 sub={} username={} id={}", sub, safeUsername, user.getId());
            return user;
        }

        existing.setSsoSub(sub);
        if (!safeUsername.isBlank()) {
            existing.setUsername(safeUsername);
        }
        existing.setNickname(safeNickname(nickname, existing.getNickname()));
        if (email != null && !email.isBlank()) {
            existing.setEmail(email);
        }
        if (avatarUrl != null && !avatarUrl.isBlank()) {
            existing.setAvatarUrl(avatarUrl);
        }
        existing.setRole(safeRole);
        existing.setLastLoginAt(now);
        mapper.updateById(existing);
        return existing;
    }

    /**
     * 身份中心资料变更广播的落地点：按 ssoSub 覆盖昵称与头像。
     *
     * <p>允许写 null/空串——SSO 清空头像时必须同步清空，否则本地镜像残留旧头像。
     * 角色属于博客本地，不在此列。</p>
     *
     * @return 更新的行数（0 表示本地无对应镜像，下次登录 syncSso 建立）
     */
    public int applySsoProfile(String sub, String nickname, String avatarUrl) {
        if (sub == null || sub.isBlank()) {
            return 0;
        }
        return mapper.update(null, Wrappers.<BlogUser>lambdaUpdate()
                .set(BlogUser::getNickname, nickname == null || nickname.isBlank() ? "" : nickname.trim())
                .set(BlogUser::getAvatarUrl, avatarUrl == null || avatarUrl.isBlank() ? "" : avatarUrl.trim())
                .set(BlogUser::getUpdatedAt, LocalDateTime.now())
                .eq(BlogUser::getSsoSub, sub));
    }

    private String safeNickname(String nickname, String fallback) {
        if (nickname != null && !nickname.isBlank()) {
            return nickname;
        }
        return fallback == null ? "" : fallback;
    }

    private Long parseId(String userId) {
        if (userId == null || userId.isBlank()) {
            return null;
        }
        try {
            return Long.valueOf(userId.trim());
        } catch (NumberFormatException ex) {
            return null;
        }
    }
}
