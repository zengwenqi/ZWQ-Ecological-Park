package com.agenthub.user.service;

import com.agenthub.auth.security.AuthPrincipal;
import com.agenthub.auth.service.AuthTokenStore;
import com.agenthub.auth.service.PasswordPolicy;
import com.agenthub.common.crypto.RsaCipher;
import com.agenthub.common.error.BusinessException;
import com.agenthub.common.error.ErrorCode;
import com.agenthub.user.dto.UpdatePreferencesRequest;
import com.agenthub.user.dto.UpdateProfileRequest;
import com.agenthub.user.entity.User;
import com.agenthub.user.mapper.UserMapper;
import com.agenthub.user.vo.PreferencesVO;
import com.agenthub.user.vo.UserVO;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;

/**
 * 个人资料、改密与偏好，契约见 05 §12.1。
 */
@Service
public class UserProfileService {

    private static final Logger log = LoggerFactory.getLogger(UserProfileService.class);

    private final UserMapper userMapper;
    private final UserService userService;
    private final PasswordEncoder passwordEncoder;
    private final AuthTokenStore tokenStore;
    private final RsaCipher rsaCipher;

    public UserProfileService(UserMapper userMapper,
                              UserService userService,
                              PasswordEncoder passwordEncoder,
                              AuthTokenStore tokenStore,
                              RsaCipher rsaCipher) {
        this.userMapper = userMapper;
        this.userService = userService;
        this.passwordEncoder = passwordEncoder;
        this.tokenStore = tokenStore;
        this.rsaCipher = rsaCipher;
    }

    public UserVO updateProfile(String userId, UpdateProfileRequest request) {
        requireUser(userId);

        User patch = new User();
        patch.setId(userId);
        if (request.nickname() != null) {
            patch.setNickname(ProfilePolicy.requireNickname(request.nickname()));
        }
        if (request.avatarUrl() != null) {
            patch.setAvatarUrl(ProfilePolicy.requireAvatar(request.avatarUrl()));
        }
        boolean changed = patch.getNickname() != null || patch.getAvatarUrl() != null;
        if (changed) {
            patch.setUpdatedAt(LocalDateTime.now(ZoneOffset.UTC));
            userMapper.updateById(patch);
            log.info("资料已更新 userId={} fields={}", userId,
                    (patch.getNickname() != null ? "nickname " : "") + (patch.getAvatarUrl() != null ? "avatar" : ""));
        }
        return userService.toVo(requireUser(userId));
    }

    /**
     * 改密成功后吊销该用户全部设备的 Refresh Token，并把当前 Access Token 放入黑名单。
     */
    public void changePassword(AuthPrincipal principal, String oldPassword, String newPassword) {
        User user = requireUser(principal.userId());
        // 前端 RSA 分段加密传输：先解密再比对与校验
        oldPassword = rsaCipher.decryptOrThrow(oldPassword);
        newPassword = rsaCipher.decryptOrThrow(newPassword);
        if (!passwordEncoder.matches(oldPassword, user.getPasswordHash())) {
            throw new BusinessException(ErrorCode.OLD_PASSWORD_INCORRECT);
        }
        PasswordPolicy.validate(newPassword);

        User patch = new User();
        patch.setId(user.getId());
        patch.setPasswordHash(passwordEncoder.encode(newPassword));
        patch.setUpdatedAt(LocalDateTime.now(ZoneOffset.UTC));
        userMapper.updateById(patch);

        tokenStore.revokeAllRefreshTokens(user.getId());
        if (principal.jti() != null && principal.expiresAt() != null) {
            // 个人访问令牌不在 JWT 黑名单体系内，改密后由用户主动吊销
            Duration remaining = Duration.between(Instant.now(), principal.expiresAt());
            tokenStore.blacklistAccessToken(principal.jti(), remaining);
        }
        log.info("密码已修改 userId={}，已吊销全部会话", user.getId());
    }

    public PreferencesVO preferences(String userId) {
        return toPreferences(requireUser(userId));
    }

    public PreferencesVO updatePreferences(String userId, UpdatePreferencesRequest request) {
        User user = requireUser(userId);

        User patch = new User();
        patch.setId(userId);
        if (request.memoryEnabled() != null) {
            patch.setMemoryEnabled(request.memoryEnabled());
        }
        if (request.theme() != null) {
            patch.setTheme(ProfilePolicy.requireTheme(request.theme()));
        }
        if (request.defaultMode() != null) {
            patch.setDefaultMode(ProfilePolicy.requireMode(request.defaultMode()));
        }
        List<String> kbIds = ProfilePolicy.requireKbIds(request.defaultKbIds());
        if (kbIds != null) {
            patch.setDefaultKbIds(kbIds);
        }
        boolean changed = patch.getMemoryEnabled() != null
                || patch.getTheme() != null
                || patch.getDefaultMode() != null
                || patch.getDefaultKbIds() != null;
        if (changed) {
            patch.setUpdatedAt(LocalDateTime.now(ZoneOffset.UTC));
            userMapper.updateById(patch);
            log.debug("偏好已更新 userId={}", userId);
        }
        return toPreferences(requireUser(userId));
    }

    private PreferencesVO toPreferences(User user) {
        return new PreferencesVO(
                Boolean.TRUE.equals(user.getMemoryEnabled()),
                StringUtils.hasText(user.getTheme()) ? user.getTheme() : ProfilePolicy.THEME_LIGHT,
                StringUtils.hasText(user.getDefaultMode()) ? user.getDefaultMode() : ProfilePolicy.MODE_AUTO,
                user.getDefaultKbIds() == null ? List.of() : user.getDefaultKbIds());
    }

    private User requireUser(String userId) {
        User user = userService.findById(userId);
        if (user == null) {
            throw new BusinessException(ErrorCode.UNAUTHORIZED);
        }
        return user;
    }
}
