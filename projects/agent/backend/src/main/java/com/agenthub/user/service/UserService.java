package com.agenthub.user.service;

import com.agenthub.common.error.BusinessException;
import com.agenthub.common.error.ErrorCode;
import com.agenthub.common.util.Ulid;
import com.agenthub.config.AppProperties;
import com.agenthub.user.entity.Role;
import com.agenthub.user.entity.User;
import com.agenthub.user.mapper.RoleMapper;
import com.agenthub.user.mapper.UserMapper;
import com.agenthub.user.vo.UserVO;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 用户读取与创建。角色编码按 roleId 缓存，角色为启动期种子数据，不会在运行期变化。
 */
@Service
public class UserService {

    public static final String ROLE_USER = "user";
    public static final String ROLE_ADMIN = "admin";
    public static final int STATUS_DISABLED = 2;

    private final UserMapper userMapper;
    private final RoleMapper roleMapper;
    private final PasswordEncoder passwordEncoder;
    private final AppProperties properties;
    private final Map<String, String> roleCodeCache = new ConcurrentHashMap<>();

    public UserService(UserMapper userMapper,
                       RoleMapper roleMapper,
                       PasswordEncoder passwordEncoder,
                       AppProperties properties) {
        this.userMapper = userMapper;
        this.roleMapper = roleMapper;
        this.passwordEncoder = passwordEncoder;
        this.properties = properties;
    }

    /**
     * 按用户名或邮箱查询，调用方需先归一化为小写。
     */
    public User findByAccount(String account) {
        if (!StringUtils.hasText(account)) {
            return null;
        }
        return userMapper.selectOne(Wrappers.<User>lambdaQuery()
                .eq(User::getUsername, account)
                .or()
                .eq(User::getEmail, account)
                .last("limit 1"));
    }

    public User findById(String id) {
        return StringUtils.hasText(id) ? userMapper.selectById(id) : null;
    }

    /**
     * 按邮箱查询，调用方需先归一化为小写。
     */
    public User findByEmail(String email) {
        if (!StringUtils.hasText(email)) {
            return null;
        }
        return userMapper.selectOne(Wrappers.<User>lambdaQuery()
                .eq(User::getEmail, email)
                .last("limit 1"));
    }

    /**
     * 按统一身份（issuer + sub）查询已绑定账号。
     */
    public User findBySso(String issuer, String sub) {
        if (!StringUtils.hasText(issuer) || !StringUtils.hasText(sub)) {
            return null;
        }
        return userMapper.selectOne(Wrappers.<User>lambdaQuery()
                .eq(User::getSsoIssuer, issuer)
                .eq(User::getSsoSub, sub)
                .last("limit 1"));
    }

    /**
     * 按用户名查询，调用方需先归一化为小写。
     */
    public User findByUsername(String username) {
        if (!StringUtils.hasText(username)) {
            return null;
        }
        return userMapper.selectOne(Wrappers.<User>lambdaQuery()
                .eq(User::getUsername, username)
                .last("limit 1"));
    }

    /**
     * 统一身份登录后的账号映射：sub → 邮箱 → 用户名 依次认领历史账号，都没有才新建。
     *
     * <p>角色只在新建时取统一身份的初始值，之后以本地角色为准，避免身份中心提权直接影响控制面。</p>
     */
    public User syncSso(String issuer, String sub, String username, String nickname, String email,
                        String avatarUrl, String role) {
        if (!StringUtils.hasText(sub)) {
            throw new BusinessException(ErrorCode.UNAUTHORIZED, "统一身份未返回用户标识");
        }
        String normalizedEmail = normalize(email);
        String normalizedUsername = normalize(username);
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);

        User user = findBySso(issuer, sub);
        if (user == null) {
            User claimed = findByEmail(normalizedEmail);
            if (claimed == null) {
                claimed = findByUsername(normalizedUsername);
            }
            if (claimed != null) {
                boolean boundElsewhere = StringUtils.hasText(claimed.getSsoSub())
                        && !(issuer.equals(claimed.getSsoIssuer()) && sub.equals(claimed.getSsoSub()));
                if (boundElsewhere) {
                    throw new BusinessException(ErrorCode.BAD_REQUEST, "该账号已绑定其他统一身份，请使用原账号登录");
                }
                user = claimed;
            }
        }

        if (user == null) {
            return createSsoUser(issuer, sub, normalizedUsername, nickname, normalizedEmail, avatarUrl, role);
        }

        // 绑定关系与资料同步：本地负责角色/配额/状态，身份中心负责昵称、邮箱、头像
        User patch = new User();
        patch.setId(user.getId());
        patch.setSsoIssuer(issuer);
        patch.setSsoSub(sub);
        if (StringUtils.hasText(nickname)) {
            patch.setNickname(nickname);
            user.setNickname(nickname);
        }
        if (normalizedEmail != null) {
            patch.setEmail(normalizedEmail);
            user.setEmail(normalizedEmail);
        }
        if (StringUtils.hasText(avatarUrl)) {
            patch.setAvatarUrl(avatarUrl);
            user.setAvatarUrl(avatarUrl);
        }
        patch.setUpdatedAt(now);
        userMapper.updateById(patch);
        user.setSsoIssuer(issuer);
        user.setSsoSub(sub);
        return user;
    }

    /**
     * 身份中心资料变更广播的落地点：按 ssoSub 覆盖昵称与头像。
     *
     * <p>与 syncSso 不同，这里允许写 null/空串——SSO 清空头像时必须同步清空，
     * 否则本地镜像会残留旧头像。角色/配额/状态属于本地，不在此列。</p>
     *
     * @return 更新的行数（0 表示本地无对应镜像，下次登录会由 syncSso 建立）
     */
    public int applySsoProfile(String sub, String nickname, String avatarUrl) {
        if (!StringUtils.hasText(sub)) {
            return 0;
        }
        return userMapper.update(null, Wrappers.<User>lambdaUpdate()
                .set(User::getNickname, nickname == null || nickname.isBlank() ? null : nickname.trim())
                .set(User::getAvatarUrl, avatarUrl == null || avatarUrl.isBlank() ? null : avatarUrl.trim())
                .set(User::getUpdatedAt, LocalDateTime.now(ZoneOffset.UTC))
                .eq(User::getSsoSub, sub));
    }

    /**
     * 统一身份首次登录建号：无本地密码，角色取身份中心的初始值。
     */
    public User createSsoUser(String issuer, String sub, String username, String nickname, String email,
                              String avatarUrl, String role) {
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        String roleCode = ROLE_ADMIN.equals(role) ? ROLE_ADMIN : ROLE_USER;

        User user = new User();
        user.setId(Ulid.generate());
        user.setUsername(uniqueUsername(username, sub));
        user.setEmail(email);
        user.setNickname(StringUtils.hasText(nickname) ? nickname
                : (StringUtils.hasText(username) ? username : "新用户"));
        user.setAvatarUrl(StringUtils.hasText(avatarUrl) ? avatarUrl : null);
        user.setRoleId(requireRoleId(roleCode));
        user.setSsoIssuer(issuer);
        user.setSsoSub(sub);
        user.setStatus(1);
        user.setDailyTokenQuota(properties.limits().dailyTokenQuota());
        user.setMemoryEnabled(properties.limits().memoryDefaultEnabled());
        user.setDefaultMode("auto");
        user.setCreatedAt(now);
        user.setUpdatedAt(now);
        user.setDeleted(0);
        try {
            userMapper.insert(user);
        } catch (DuplicateKeyException ex) {
            throw new BusinessException(ErrorCode.USER_EXISTS, "用户名或邮箱已被占用");
        }
        return user;
    }

    /** 用户名冲突时追加序号，保证本地登录名唯一且长度可控 */
    private String uniqueUsername(String username, String sub) {
        String base = StringUtils.hasText(username) ? username
                : "sso_" + sub.replaceAll("[^a-zA-Z0-9]", "");
        if (base.length() > 48) {
            base = base.substring(0, 48);
        }
        String candidate = base;
        int suffix = 2;
        while (existsByUsername(candidate)) {
            candidate = base + suffix;
            suffix++;
        }
        return candidate;
    }

    private String normalize(String value) {
        return StringUtils.hasText(value) ? value.trim().toLowerCase() : null;
    }

    /**
     * 覆盖密码摘要，供忘记密码重置使用。
     */
    public void updatePasswordHash(String userId, String passwordHash) {
        User patch = new User();
        patch.setId(userId);
        patch.setPasswordHash(passwordHash);
        patch.setUpdatedAt(LocalDateTime.now(ZoneOffset.UTC));
        userMapper.updateById(patch);
    }

    public String roleCodeOf(User user) {
        return roleCodeCache.computeIfAbsent(user.getRoleId(), roleId -> {
            Role role = roleMapper.selectById(roleId);
            return role != null ? role.getCode() : ROLE_USER;
        });
    }

    /**
     * 按角色编码解析角色 ID，供管理员修改用户角色使用。
     */
    public String roleIdOf(String roleCode) {
        if (!ROLE_USER.equals(roleCode) && !ROLE_ADMIN.equals(roleCode)) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "角色仅支持 user 或 admin");
        }
        return requireRoleId(roleCode);
    }

    public boolean existsByUsername(String username) {
        return userMapper.selectCount(Wrappers.<User>lambdaQuery().eq(User::getUsername, username)) > 0;
    }

    public boolean existsByEmail(String email) {
        return StringUtils.hasText(email)
                && userMapper.selectCount(Wrappers.<User>lambdaQuery().eq(User::getEmail, email)) > 0;
    }

    public boolean adminExists() {
        Role adminRole = roleMapper.selectOne(Wrappers.<Role>lambdaQuery().eq(Role::getCode, ROLE_ADMIN));
        if (adminRole == null) {
            return false;
        }
        return userMapper.selectCount(Wrappers.<User>lambdaQuery().eq(User::getRoleId, adminRole.getId())) > 0;
    }

    /** 全部启用状态的管理员 ID，供系统告警等广播通知使用。 */
    public java.util.List<String> adminUserIds() {
        Role adminRole = roleMapper.selectOne(Wrappers.<Role>lambdaQuery().eq(Role::getCode, ROLE_ADMIN));
        if (adminRole == null) {
            return java.util.List.of();
        }
        return userMapper.selectList(Wrappers.<User>lambdaQuery()
                        .eq(User::getRoleId, adminRole.getId())
                        .eq(User::getStatus, 1))
                .stream()
                .map(User::getId)
                .toList();
    }

    public User createUser(String username, String email, String rawPassword, String nickname, String roleCode) {
        String roleId = requireRoleId(roleCode);
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);

        User user = new User();
        user.setId(Ulid.generate());
        user.setUsername(username);
        user.setEmail(StringUtils.hasText(email) ? email : null);
        user.setPasswordHash(passwordEncoder.encode(rawPassword));
        user.setNickname(nickname);
        user.setRoleId(roleId);
        user.setStatus(1);
        user.setDailyTokenQuota(properties.limits().dailyTokenQuota());
        user.setMemoryEnabled(properties.limits().memoryDefaultEnabled());
        user.setDefaultMode("auto");
        user.setCreatedAt(now);
        user.setUpdatedAt(now);
        user.setDeleted(0);
        try {
            userMapper.insert(user);
        } catch (DuplicateKeyException ex) {
            throw new BusinessException(ErrorCode.USER_EXISTS, "用户名或邮箱已被占用");
        }
        return user;
    }

    /**
     * 更新最近登录时间并返回本次写入值，便于登录响应直接复用。
     */
    public LocalDateTime touchLastLogin(String userId) {
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        userMapper.update(null, Wrappers.<User>lambdaUpdate()
                .set(User::getLastLoginAt, now)
                .eq(User::getId, userId));
        return now;
    }

    public UserVO toVo(User user) {
        return new UserVO(
                user.getId(),
                user.getUsername(),
                user.getEmail(),
                user.getNickname(),
                user.getAvatarUrl(),
                roleCodeOf(user),
                user.getStatus(),
                user.getDailyTokenQuota(),
                Boolean.TRUE.equals(user.getMemoryEnabled()),
                user.getDefaultMode(),
                toEpochMillis(user.getLastLoginAt()),
                toEpochMillis(user.getCreatedAt()));
    }

    private String requireRoleId(String roleCode) {
        Role role = roleMapper.selectOne(Wrappers.<Role>lambdaQuery().eq(Role::getCode, roleCode));
        if (role == null) {
            throw new IllegalStateException("角色未初始化: " + roleCode + "，请检查 Flyway 迁移是否执行");
        }
        roleCodeCache.putIfAbsent(role.getId(), role.getCode());
        return role.getId();
    }

    private Long toEpochMillis(LocalDateTime value) {
        return value == null ? null : value.toInstant(ZoneOffset.UTC).toEpochMilli();
    }
}
