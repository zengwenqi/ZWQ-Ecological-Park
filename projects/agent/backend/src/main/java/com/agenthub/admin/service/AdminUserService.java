package com.agenthub.admin.service;

import com.agenthub.auth.security.AuthPrincipal;
import com.agenthub.auth.service.AuthTokenStore;
import com.agenthub.auth.service.PasswordPolicy;
import com.agenthub.auth.service.PersonalAccessTokenService;
import com.agenthub.auth.service.TrustedDeviceService;
import com.agenthub.common.api.PageResult;
import com.agenthub.common.crypto.RsaCipher;
import com.agenthub.common.error.BusinessException;
import com.agenthub.common.error.ErrorCode;
import com.agenthub.notification.NotificationService;
import com.agenthub.tool.entity.AuditLog;
import com.agenthub.tool.service.AuditLogService;
import com.agenthub.tool.service.ToolAccessService;
import com.agenthub.user.entity.User;
import com.agenthub.user.mapper.UserMapper;
import com.agenthub.user.service.UserService;
import com.agenthub.user.vo.UserVO;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * 用户管理，接口见 05 §12.9。
 *
 * <p>禁用用户时立即吊销其 Refresh Token，使该账号所有设备失效；
 * 变更写入审计日志，detail 只记录字段级差异。</p>
 */
@Service
public class AdminUserService {

    private static final Logger log = LoggerFactory.getLogger(AdminUserService.class);

    private static final int PAGE_SIZE_MAX = 100;
    private static final int STATUS_ACTIVE = 1;
    private static final int STATUS_DISABLED = 2;

    private final UserMapper userMapper;
    private final UserService userService;
    private final ToolAccessService accessService;
    private final AuthTokenStore authTokenStore;
    private final TrustedDeviceService trustedDeviceService;
    private final PersonalAccessTokenService personalAccessTokenService;
    private final AuditLogService auditLogService;
    private final PasswordEncoder passwordEncoder;
    private final NotificationService notificationService;
    private final RsaCipher rsaCipher;

    public AdminUserService(UserMapper userMapper,
                            UserService userService,
                            ToolAccessService accessService,
                            AuthTokenStore authTokenStore,
                            TrustedDeviceService trustedDeviceService,
                            PersonalAccessTokenService personalAccessTokenService,
                            AuditLogService auditLogService,
                            PasswordEncoder passwordEncoder,
                            NotificationService notificationService,
                            RsaCipher rsaCipher) {
        this.userMapper = userMapper;
        this.userService = userService;
        this.accessService = accessService;
        this.authTokenStore = authTokenStore;
        this.trustedDeviceService = trustedDeviceService;
        this.personalAccessTokenService = personalAccessTokenService;
        this.auditLogService = auditLogService;
        this.passwordEncoder = passwordEncoder;
        this.notificationService = notificationService;
        this.rsaCipher = rsaCipher;
    }

    public PageResult<UserVO> list(String keyword, Integer status, int page, int size) {
        int currentPage = Math.max(1, page);
        int pageSize = Math.min(Math.max(1, size), PAGE_SIZE_MAX);
        var query = Wrappers.<User>lambdaQuery();
        if (StringUtils.hasText(keyword)) {
            String prefix = keyword.trim();
            query.and(wrapper -> wrapper
                    .likeRight(User::getUsername, prefix)
                    .or()
                    .likeRight(User::getNickname, prefix));
        }
        if (status != null) {
            query.eq(User::getStatus, status);
        }
        long total = userMapper.selectCount(query);
        List<User> rows = userMapper.selectList(query
                .orderByDesc(User::getCreatedAt)
                .last("LIMIT " + pageSize + " OFFSET " + (long) (currentPage - 1) * pageSize));
        return new PageResult<>(rows.stream().map(userService::toVo).toList(), total, currentPage, pageSize);
    }

    public UserVO update(AuthPrincipal principal, String userId,
                         Integer status, Integer dailyTokenQuota, String role) {
        accessService.requireAdmin(principal);
        if (status != null && status != STATUS_ACTIVE && status != STATUS_DISABLED) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "状态仅支持 1（正常）或 2（禁用）");
        }
        if (dailyTokenQuota != null && dailyTokenQuota < 0) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "每日配额不能为负数");
        }
        if (role != null && !UserService.ROLE_USER.equals(role) && !UserService.ROLE_ADMIN.equals(role)) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "角色仅支持 user 或 admin");
        }
        User user = userMapper.selectById(userId);
        if (user == null) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "用户不存在");
        }
        if (status != null && status == STATUS_DISABLED && userId.equals(principal.userId())) {
            throw new BusinessException(ErrorCode.FORBIDDEN, "不能禁用当前登录的管理员账号");
        }

        String currentRole = userService.roleCodeOf(user);
        boolean roleChanged = role != null && !Objects.equals(role, currentRole);
        String targetRoleId = null;
        if (roleChanged) {
            if (userId.equals(principal.userId())) {
                throw new BusinessException(ErrorCode.FORBIDDEN, "不能修改当前登录管理员的角色");
            }
            if (UserService.ROLE_ADMIN.equals(currentRole)
                    && UserService.ROLE_USER.equals(role)
                    && Objects.equals(user.getStatus(), STATUS_ACTIVE)
                    && userService.adminUserIds().size() <= 1) {
                throw new BusinessException(ErrorCode.FORBIDDEN, "不能移除最后一个启用状态的管理员");
            }
            targetRoleId = userService.roleIdOf(role);
        }

        Map<String, Object> before = new LinkedHashMap<>();
        Map<String, Object> after = new LinkedHashMap<>();
        User patch = new User();
        patch.setId(userId);
        if (status != null && !Objects.equals(status, user.getStatus())) {
            before.put("status", user.getStatus());
            after.put("status", status);
            patch.setStatus(status);
        }
        if (dailyTokenQuota != null && !Objects.equals(dailyTokenQuota, user.getDailyTokenQuota())) {
            before.put("dailyTokenQuota", user.getDailyTokenQuota());
            after.put("dailyTokenQuota", dailyTokenQuota);
            patch.setDailyTokenQuota(dailyTokenQuota);
        }
        if (roleChanged) {
            before.put("role", currentRole);
            after.put("role", role);
            patch.setRoleId(targetRoleId);
        }
        if (!before.isEmpty()) {
            patch.setUpdatedAt(LocalDateTime.now(ZoneOffset.UTC));
            userMapper.updateById(patch);
        }
        if (roleChanged || (status != null && status == STATUS_DISABLED)) {
            authTokenStore.revokeAllRefreshTokens(userId);
        }

        Map<String, Object> detail = new LinkedHashMap<>();
        detail.put("before", before);
        detail.put("after", after);
        auditLogService.record(principal.userId(), AuditLog.ACTION_USER_UPDATE, "user", userId, detail, true);
        log.info("用户管理更新 admin={} userId={} before={} after={}",
                principal.userId(), userId, before, after);

        User updated = userMapper.selectById(userId);
        return userService.toVo(updated == null ? user : updated);
    }

    /**
     * 管理员删除账号：软删除用户并立即回收该账号的全部访问凭证。
     *
     * <p>删除前要求再次输入目标用户名，避免误操作；不允许删除当前登录账号，
     * 也不允许删除最后一个启用状态的管理员。会话、刷新令牌、个人访问令牌
     * 与信任设备一并失效，账号数据保留用于审计追溯。</p>
     */
    public void delete(AuthPrincipal principal, String userId, String confirmUsername) {
        accessService.requireAdmin(principal);
        User user = userMapper.selectById(userId);
        if (user == null) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "用户不存在或已被删除");
        }
        if (userId.equals(principal.userId())) {
            throw new BusinessException(ErrorCode.FORBIDDEN, "不能删除当前登录的管理员账号");
        }
        if (!StringUtils.hasText(confirmUsername)
                || !confirmUsername.trim().equals(user.getUsername())) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "请输入目标用户的完整用户名以确认删除");
        }
        String role = userService.roleCodeOf(user);
        if (UserService.ROLE_ADMIN.equals(role)
                && Objects.equals(user.getStatus(), STATUS_ACTIVE)
                && userService.adminUserIds().size() <= 1) {
            throw new BusinessException(ErrorCode.FORBIDDEN, "不能删除最后一个启用状态的管理员");
        }

        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        int updated = userMapper.update(null, Wrappers.<User>lambdaUpdate()
                .set(User::getDeleted, 1)
                .set(User::getStatus, STATUS_DISABLED)
                .set(User::getUpdatedAt, now)
                .eq(User::getId, userId));
        if (updated == 0) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "用户不存在或已被删除");
        }

        authTokenStore.revokeAllRefreshTokens(userId);
        authTokenStore.revokeAllSessions(userId);
        trustedDeviceService.revokeAll(userId);
        personalAccessTokenService.revokeAll(userId);

        Map<String, Object> detail = new LinkedHashMap<>();
        detail.put("username", user.getUsername());
        detail.put("role", role);
        detail.put("status", user.getStatus());
        auditLogService.record(principal.userId(), AuditLog.ACTION_USER_DELETE, "user", userId, detail, true);
        log.info("用户管理删除 admin={} userId={} username={}", principal.userId(), userId, user.getUsername());
    }

    /**
     * 管理员重置用户密码：校验密码策略、吊销该用户全部会话并发送安全通知。
     */
    public void resetPassword(AuthPrincipal principal, String userId, String newPassword) {
        accessService.requireAdmin(principal);
        User user = userMapper.selectById(userId);
        if (user == null) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "用户不存在");
        }
        // 前端 RSA 分段加密传输：先解密再校验密码策略
        newPassword = rsaCipher.decryptOrThrow(newPassword);
        PasswordPolicy.validate(newPassword);
        userService.updatePasswordHash(userId, passwordEncoder.encode(newPassword));
        authTokenStore.revokeAllRefreshTokens(userId);
        notificationService.notifyPasswordReset(userId);

        Map<String, Object> detail = new LinkedHashMap<>();
        detail.put("operator", principal.userId());
        auditLogService.record(principal.userId(), AuditLog.ACTION_USER_PASSWORD_RESET,
                "user", userId, detail, true);
        log.info("管理员重置用户密码 admin={} userId={}", principal.userId(), userId);
    }
}
