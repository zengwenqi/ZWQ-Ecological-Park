package com.agenthub.sso.user;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.agenthub.sso.common.Crypto;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Locale;

/**
 * 账号查询与校验。只存 BCrypt 摘要，任何环节都不回显或落盘明文密码。
 */
@Service
public class SsoUserService {

    private final SsoUserMapper mapper;
    private final PasswordEncoder passwordEncoder;
    private final ProfileChangePublisher profileChangePublisher;

    public SsoUserService(SsoUserMapper mapper, PasswordEncoder passwordEncoder,
                          ProfileChangePublisher profileChangePublisher) {
        this.mapper = mapper;
        this.passwordEncoder = passwordEncoder;
        this.profileChangePublisher = profileChangePublisher;
    }

    public SsoUser findById(String id) {
        return StringUtils.hasText(id) ? mapper.selectById(id) : null;
    }

    /** 账号归一化为小写后按用户名或邮箱匹配 */
    public SsoUser findByAccount(String account) {
        if (!StringUtils.hasText(account)) {
            return null;
        }
        String normalized = account.trim().toLowerCase(Locale.ROOT);
        return mapper.selectOne(Wrappers.<SsoUser>lambdaQuery()
                .eq(SsoUser::getUsername, normalized)
                .or()
                .eq(SsoUser::getEmail, normalized)
                .last("limit 1"));
    }

    /** 按邮箱精确查找（找回密码用，避免用户名与邮箱重名时误判） */
    public SsoUser findByEmail(String email) {
        if (!StringUtils.hasText(email)) {
            return null;
        }
        return mapper.selectOne(Wrappers.<SsoUser>lambdaQuery()
                .eq(SsoUser::getEmail, email.trim().toLowerCase(Locale.ROOT))
                .last("limit 1"));
    }

    /** 校验密码：账号不存在与密码错误返回同一结果，避免账号探测 */
    public SsoUser authenticate(String account, String password) {
        SsoUser user = findByAccount(account);
        if (user == null || !user.active()) {
            return null;
        }
        if (!passwordEncoder.matches(password == null ? "" : password, user.getPasswordHash())) {
            return null;
        }
        return user;
    }

    public void touchLogin(String userId) {
        SsoUser patch = new SsoUser();
        patch.setId(userId);
        patch.setLastLoginAt(LocalDateTime.now(ZoneOffset.UTC));
        patch.setUpdatedAt(LocalDateTime.now(ZoneOffset.UTC));
        mapper.updateById(patch);
    }

    public boolean usernameTaken(String username) {
        return StringUtils.hasText(username) && mapper.selectCount(Wrappers.<SsoUser>lambdaQuery()
                .eq(SsoUser::getUsername, username.trim().toLowerCase(Locale.ROOT))) > 0;
    }

    public boolean emailTaken(String email) {
        return StringUtils.hasText(email) && mapper.selectCount(Wrappers.<SsoUser>lambdaQuery()
                .eq(SsoUser::getEmail, email.trim().toLowerCase(Locale.ROOT))) > 0;
    }

    /** 账号中心修改昵称与头像；空字符串表示清空头像 */
    public SsoUser updateProfile(String userId, String nickname, String avatarUrl) {
        SsoUser patch = new SsoUser();
        patch.setId(userId);
        patch.setNickname(StringUtils.hasText(nickname) ? nickname.trim() : null);
        patch.setAvatarUrl(StringUtils.hasText(avatarUrl) ? avatarUrl.trim() : null);
        patch.setUpdatedAt(LocalDateTime.now(ZoneOffset.UTC));
        mapper.updateById(patch);
        SsoUser updated = findById(userId);
        // 广播给已接入的业务系统；账号中心改昵称、上传头像都走这里，单点覆盖
        profileChangePublisher.publish(userId, patch.getNickname(), patch.getAvatarUrl());
        return updated;
    }

    public void updatePassword(String userId, String rawPassword) {
        SsoUser patch = new SsoUser();
        patch.setId(userId);
        patch.setPasswordHash(passwordEncoder.encode(rawPassword));
        patch.setUpdatedAt(LocalDateTime.now(ZoneOffset.UTC));
        mapper.updateById(patch);
    }

    public SsoUser create(String username, String email, String rawPassword, String nickname,
                          String avatarUrl, String role) {
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        SsoUser user = new SsoUser();
        user.setId(Crypto.randomId());
        user.setUsername(username.trim().toLowerCase(Locale.ROOT));
        user.setEmail(email == null ? null : email.trim().toLowerCase(Locale.ROOT));
        user.setPasswordHash(passwordEncoder.encode(rawPassword));
        user.setNickname(StringUtils.hasText(nickname) ? nickname.trim() : username);
        user.setAvatarUrl(avatarUrl);
        user.setRole(role == null ? "user" : role);
        user.setStatus(1);
        user.setCreatedAt(now);
        user.setUpdatedAt(now);
        mapper.insert(user);
        return user;
    }

    public long count() {
        return mapper.selectCount(null);
    }
}
