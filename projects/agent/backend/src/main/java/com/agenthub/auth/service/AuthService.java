package com.agenthub.auth.service;

import com.agenthub.auth.dto.LoginRequest;
import com.agenthub.auth.dto.LoginResponse;
import com.agenthub.auth.dto.LoginVerifyRequest;
import com.agenthub.auth.dto.RefreshRequest;
import com.agenthub.auth.dto.RegisterRequest;
import com.agenthub.auth.dto.TokenResponse;
import com.agenthub.auth.entity.UserTrustedDevice;
import com.agenthub.auth.security.AuthPrincipal;
import com.agenthub.auth.security.JwtService;
import com.agenthub.auth.util.ClientIps;
import com.agenthub.auth.util.UserAgents;
import com.agenthub.common.crypto.RsaCipher;
import com.agenthub.common.error.BusinessException;
import com.agenthub.common.error.ErrorCode;
import com.agenthub.common.util.Ulid;
import com.agenthub.config.AppProperties;
import com.agenthub.notification.NotificationService;
import com.agenthub.notification.entity.Notification;
import com.agenthub.tool.entity.AuditLog;
import com.agenthub.tool.service.AuditLogService;
import com.agenthub.user.entity.User;
import com.agenthub.user.service.UserService;
import com.agenthub.user.vo.UserVO;
import jakarta.servlet.http.HttpServletRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.time.Duration;
import java.time.Instant;
import java.util.Locale;
import java.util.Map;

/**
 * 认证核心流程：登录锁定、令牌签发与轮换、登出黑名单、自助注册、
 * 新设备信任风控（设备为锚点 + 邮箱验证码挑战 + 30 天滚动信任）。
 */
@Service
public class AuthService {

    private static final Logger log = LoggerFactory.getLogger(AuthService.class);

    /** 设备类型：当前为全域单会话策略，槽位按设备划分，预留未来「PC 与手机各保留一处登录」 */
    private static final String DEVICE_WEB = "web";
    private static final String DEVICE_APP = "app";

    private final UserService userService;
    private final JwtService jwtService;
    private final AuthTokenStore tokenStore;
    private final LoginAttemptService loginAttemptService;
    private final PasswordEncoder passwordEncoder;
    private final AppProperties properties;
    private final AuditLogService auditLogService;
    private final RsaCipher rsaCipher;
    private final TrustedDeviceService trustedDeviceService;
    private final LoginChallengeStore challengeStore;
    private final PasswordResetMailer mailer;
    private final RegionLocator regionLocator;
    private final NotificationService notificationService;

    public AuthService(UserService userService,
                       JwtService jwtService,
                       AuthTokenStore tokenStore,
                       LoginAttemptService loginAttemptService,
                       PasswordEncoder passwordEncoder,
                       AppProperties properties,
                       AuditLogService auditLogService,
                       RsaCipher rsaCipher,
                       TrustedDeviceService trustedDeviceService,
                       LoginChallengeStore challengeStore,
                       PasswordResetMailer mailer,
                       RegionLocator regionLocator,
                       NotificationService notificationService) {
        this.userService = userService;
        this.jwtService = jwtService;
        this.tokenStore = tokenStore;
        this.loginAttemptService = loginAttemptService;
        this.passwordEncoder = passwordEncoder;
        this.properties = properties;
        this.auditLogService = auditLogService;
        this.rsaCipher = rsaCipher;
        this.trustedDeviceService = trustedDeviceService;
        this.challengeStore = challengeStore;
        this.mailer = mailer;
        this.regionLocator = regionLocator;
        this.notificationService = notificationService;
    }

    public LoginResponse login(LoginRequest request, HttpServletRequest httpRequest) {
        String account = normalize(request.account());
        if (loginAttemptService.isLocked(account)) {
            throw lockedException(account);
        }

        // 前端 RSA 分段加密传输：先解密再走 BCrypt 比对
        String password = rsaCipher.decryptOrThrow(request.password());
        User user = userService.findByAccount(account);
        if (user == null || !passwordEncoder.matches(password, user.getPasswordHash())) {
            // 无论账号是否存在都累计失败次数，避免通过错误信息探测账号
            loginAttemptService.recordFailure(account);
            auditLogService.record(null, AuditLog.ACTION_AUTH_LOGIN, "user", "", Map.of("account", account), false);
            throw new BusinessException(ErrorCode.INVALID_CREDENTIALS);
        }
        if (isDisabled(user)) {
            throw new BusinessException(ErrorCode.ACCOUNT_DISABLED);
        }

        loginAttemptService.reset(account);

        boolean rememberMe = Boolean.TRUE.equals(request.rememberMe());
        String deviceType = normalizeDeviceType(request.deviceType());
        String deviceId = StringUtils.hasText(request.deviceId()) ? request.deviceId().trim() : null;
        String ip = ClientIps.resolve(httpRequest);
        String region = regionLocator.locate(ip);
        String deviceName = UserAgents.summarize(httpRequest.getHeader("User-Agent"));

        // 未携带设备标识的客户端不参与信任判定（兼容未升级版本），直接完成登录
        if (deviceId == null) {
            return completeLogin(user, rememberMe, deviceType);
        }

        UserTrustedDevice trusted = trustedDeviceService.findTrusted(user.getId(), deviceId);
        if (trusted != null) {
            // 信任设备：换 IP/换地点不拦截（信任锚点是设备而非 IP），仅当地点变化时发站内通知提醒
            String previousRegion = trusted.getLastRegion();
            trustedDeviceService.trustOrTouch(user.getId(), deviceId, deviceName, ip, region);
            LoginResponse response = completeLogin(user, rememberMe, deviceType);
            if (StringUtils.hasText(previousRegion) && StringUtils.hasText(region)
                    && !region.equals(previousRegion)) {
                notificationService.notify(user.getId(), Notification.TYPE_SECURITY, Notification.LEVEL_WARNING,
                        "常用设备在新地点登录",
                        "您的常用设备「" + deviceName + "」在新的地点（" + region + "）登录。如非本人操作，请立即修改密码。",
                        "/settings");
            }
            return response;
        }

        // 邮件通道不可用、账号未绑定邮箱或邮箱域不可投递：监控模式放行并静默信任，绝不把用户锁在门外
        String emailBlockReason = unreachableEmailReason(user, mailer.isEnabled());
        if (emailBlockReason != null) {
            return passThroughWithoutChallenge(user, deviceId, deviceName, deviceType, rememberMe,
                    ip, region, emailBlockReason);
        }

        // 新设备挑战：冻结登录环境后发送邮箱验证码，通过后信任该设备并完成登录
        LoginChallengeStore.IssuedChallenge issued = challengeStore.create(new LoginChallengeStore.ChallengeContext(
                user.getId(), deviceId, deviceName, deviceType, rememberMe, ip, region));
        PasswordResetMailer.Delivery delivery = mailer.sendLoginCode(user, issued.rawCode());
        if (delivery == PasswordResetMailer.Delivery.FAILED) {
            // 发送失败立即作废挑战并让用户重试，不静默降级为放行
            challengeStore.discard(issued.challengeId());
            throw new BusinessException(ErrorCode.MAIL_SEND_FAILED);
        }
        if (delivery == PasswordResetMailer.Delivery.DISABLED) {
            // 兜底：挑战创建后通道被关闭，降级监控模式放行
            challengeStore.discard(issued.challengeId());
            return passThroughWithoutChallenge(user, deviceId, deviceName, deviceType, rememberMe,
                    ip, region, "邮件通道已关闭");
        }

        log.info("新设备登录需邮箱验证码 userId={} deviceName={} region={}", user.getId(), deviceName, region);
        auditLogService.record(user.getId(), AuditLog.ACTION_AUTH_LOGIN, "user", user.getId(),
                Map.of("account", user.getUsername(), "deviceChallenge", true, "region", region), true);
        return LoginResponse.challenge(issued.challengeId(), maskEmail(user.getEmail()));
    }

    /**
     * 统一身份登录：密码校验由身份中心完成，这里只登记设备并签发控制面自己的令牌。
     *
     * <p>SSO 已完成人机校验，不再触发邮箱验证码挑战；但设备仍会写入信任列表，便于用户在设备管理中查看。</p>
     */
    public LoginResponse ssoLogin(User user, String deviceId, HttpServletRequest request) {
        if (isDisabled(user)) {
            throw new BusinessException(ErrorCode.ACCOUNT_DISABLED);
        }
        if (StringUtils.hasText(deviceId)) {
            String ip = ClientIps.resolve(request);
            String region = regionLocator.locate(ip);
            String deviceName = UserAgents.summarize(request.getHeader("User-Agent"));
            trustedDeviceService.trustOrTouch(user.getId(), deviceId.trim(), deviceName, ip, region);
        }
        return completeLogin(user, false, DEVICE_WEB);
    }

    /**
     * 新设备挑战验证：校验邮箱验证码，通过后登记设备信任并签发令牌。
     * 登录环境（rememberMe、设备类型、IP、归属地）以挑战创建时冻结的为准。
     */
    public LoginResponse verifyChallenge(LoginVerifyRequest request) {
        LoginChallengeStore.Verification verification = challengeStore.verify(request.challengeId(), request.code());
        switch (verification.status()) {
            case NOT_FOUND -> throw new BusinessException(ErrorCode.LOGIN_CHALLENGE_INVALID);
            case WRONG -> throw new BusinessException(ErrorCode.LOGIN_CODE_INVALID);
            case EXHAUSTED -> throw new BusinessException(ErrorCode.LOGIN_CODE_EXHAUSTED);
            case OK -> { }
        }
        LoginChallengeStore.ChallengeContext context = verification.context();
        User user = userService.findById(context.userId());
        if (user == null || isDisabled(user)) {
            throw new BusinessException(ErrorCode.LOGIN_CHALLENGE_INVALID);
        }

        // 验证通过：信任该设备 30 天（滚动），并提醒用户新设备已加入信任列表
        trustedDeviceService.trustOrTouch(user.getId(), context.deviceId(), context.deviceName(),
                context.ip(), context.region());
        LoginResponse response = completeLogin(user, context.rememberMe(), context.deviceType());
        notificationService.notify(user.getId(), Notification.TYPE_SECURITY, Notification.LEVEL_WARNING,
                "新设备已加入信任列表",
                "新设备「" + context.deviceName() + "」（" + context.region() + "）已通过邮箱验证并信任 30 天。如非本人操作，请立即修改密码。",
                "/settings");
        return response;
    }

    /** 登录收尾：刷新最近登录时间、登记单会话、签发并轮换令牌，login 与挑战验证共用 */
    private LoginResponse completeLogin(User user, boolean rememberMe, String deviceType) {
        user.setLastLoginAt(userService.touchLastLogin(user.getId()));
        Duration refreshTtl = rememberMe
                ? properties.auth().refreshTokenTtl()
                : properties.auth().refreshTokenTtlShort();
        Duration accessTtl = properties.auth().accessTokenTtl();
        String role = userService.roleCodeOf(user);

        // 单会话：每次登录生成新会话并覆盖登记（清掉所有设备槽位），其他设备的令牌在下一个请求即失效
        String sessionId = Ulid.generate();
        tokenStore.saveSession(user.getId(), sessionId, deviceType, refreshTtl,
                Instant.now().plus(properties.auth().refreshTokenAbsoluteTtl()));
        JwtService.IssuedToken accessToken = jwtService.issueAccessToken(
                user.getId(), user.getUsername(), role, accessTtl, sessionId, deviceType);
        JwtService.IssuedToken refreshToken = jwtService.issueRefreshToken(user.getId(), refreshTtl, sessionId, deviceType);
        tokenStore.saveRefreshToken(user.getId(), refreshToken.jti(), refreshToken.token(), refreshTtl);

        log.info("登录成功 userId={} username={} rememberMe={}", user.getId(), user.getUsername(), rememberMe);
        auditLogService.record(user.getId(), AuditLog.ACTION_AUTH_LOGIN, "user", user.getId(),
                Map.of("account", user.getUsername(), "rememberMe", rememberMe), true);
        return LoginResponse.session(accessToken.token(), refreshToken.token(), accessTtl.toSeconds(), userService.toVo(user));
    }

    /** 邮箱脱敏：保留本地部分前两位 + 域名，供挑战页提示验证码发送目标 */
    private String maskEmail(String email) {
        if (!StringUtils.hasText(email) || !email.contains("@")) {
            return "绑定邮箱";
        }
        int at = email.indexOf('@');
        String local = email.substring(0, at);
        String prefix = local.length() <= 2 ? local : local.substring(0, 2);
        return prefix + "***" + email.substring(at);
    }

    /**
     * 判断账号邮箱能否承载验证码投递：返回 {@code null} 表示可用，否则返回不可用原因。
     *
     * <p>保留域名（.local/.test/.invalid/.example）永远无法投递，视同未绑定邮箱，
     * 避免测试账号或历史默认地址导致新设备登录被永久锁死。</p>
     */
    private String unreachableEmailReason(User user, boolean mailEnabled) {
        if (!mailEnabled) {
            return "邮件通道未启用";
        }
        String email = user.getEmail();
        if (!StringUtils.hasText(email) || !email.contains("@")) {
            return "账号未绑定邮箱";
        }
        String domain = email.substring(email.indexOf('@') + 1).toLowerCase(Locale.ROOT);
        boolean reserved = domain.equals("localhost") || domain.endsWith(".local")
                || domain.endsWith(".invalid") || domain.endsWith(".test") || domain.endsWith(".example");
        return reserved ? "邮箱域名不可投递" : null;
    }

    /** 监控模式放行：不挑战直接登录，同时静默信任设备并发安全提醒 */
    private LoginResponse passThroughWithoutChallenge(User user, String deviceId, String deviceName,
                                                      String deviceType, boolean rememberMe,
                                                      String ip, String region, String reason) {
        trustedDeviceService.trustOrTouch(user.getId(), deviceId, deviceName, ip, region);
        LoginResponse response = completeLogin(user, rememberMe, deviceType);
        notificationService.notify(user.getId(), Notification.TYPE_SECURITY, Notification.LEVEL_WARNING,
                "检测到新设备登录",
                "新设备「" + deviceName + "」（" + region + "）已登录并加入信任列表（" + reason + "，未进行邮箱验证）。如非本人操作，请立即修改密码。",
                "/settings");
        log.warn("新设备未做邮箱挑战即放行 userId={} reason={}", user.getId(), reason);
        return response;
    }

    public TokenResponse refresh(RefreshRequest request) {
        JwtService.TokenPayload payload = jwtService.parseRefreshToken(request.refreshToken());

        // 单会话校验：会话被新登录顶替或已登出时拒绝续期，旧设备只能重新登录
        AuthTokenStore.StoredSession session = tokenStore.currentSession(payload.userId(), payload.deviceType());
        if (session == null || !session.sessionId().equals(payload.sessionId())) {
            throw new BusinessException(ErrorCode.SESSION_SUPERSEDED);
        }
        // 合规上限：即使持续活跃，达到绝对有效期也必须重新认证
        if (Instant.now().isAfter(session.absoluteDeadline())) {
            tokenStore.deleteSessionIfMatch(payload.userId(), payload.deviceType(), payload.sessionId());
            throw new BusinessException(ErrorCode.SESSION_CAP_EXCEEDED);
        }
        if (!tokenStore.consumeRefreshToken(payload.userId(), payload.jti(), request.refreshToken())) {
            throw new BusinessException(ErrorCode.REFRESH_TOKEN_INVALID);
        }

        User user = userService.findById(payload.userId());
        if (user == null) {
            throw new BusinessException(ErrorCode.REFRESH_TOKEN_INVALID);
        }
        if (isDisabled(user)) {
            throw new BusinessException(ErrorCode.ACCOUNT_DISABLED);
        }

        // 滑动续期：每次刷新重新授予完整空闲窗口，会话只在真正闲置超窗后失效
        Duration idleTtl = Duration.ofSeconds(session.idleSeconds());
        Duration accessTtl = properties.auth().accessTokenTtl();
        String role = userService.roleCodeOf(user);
        JwtService.IssuedToken accessToken = jwtService.issueAccessToken(
                user.getId(), user.getUsername(), role, accessTtl, payload.sessionId(), payload.deviceType());
        JwtService.IssuedToken refreshToken = jwtService.issueRefreshToken(
                user.getId(), idleTtl, payload.sessionId(), payload.deviceType());
        tokenStore.saveRefreshToken(user.getId(), refreshToken.jti(), refreshToken.token(), idleTtl);
        tokenStore.touchSession(user.getId(), payload.deviceType(), idleTtl);

        log.debug("刷新令牌 userId={} session={}", user.getId(), payload.sessionId());
        return new TokenResponse(accessToken.token(), refreshToken.token(), accessTtl.toSeconds());
    }

    public void logout(AuthPrincipal principal, String refreshToken) {
        if (principal == null) {
            return;
        }
        // 单会话：仅清理本人会话登记（sid 匹配才删），被顶替的旧设备无法误删新会话
        tokenStore.deleteSessionIfMatch(principal.userId(), principal.deviceType(), principal.sessionId());
        if (principal.jti() != null && principal.expiresAt() != null) {
            // 个人访问令牌不进入 JWT 黑名单，吊销通过令牌表控制
            tokenStore.blacklistAccessToken(principal.jti(), Duration.between(Instant.now(), principal.expiresAt()));
        }

        if (StringUtils.hasText(refreshToken)) {
            try {
                JwtService.TokenPayload payload = jwtService.parseRefreshToken(refreshToken);
                if (payload.userId().equals(principal.userId())) {
                    tokenStore.revokeRefreshToken(payload.userId(), payload.jti());
                }
            } catch (BusinessException ex) {
                // 登出需幂等：无效 Refresh Token 不阻断请求
                log.debug("登出时忽略无效 refreshToken: {}", ex.getMessage());
            }
        } else {
            tokenStore.revokeAllRefreshTokens(principal.userId());
        }
        log.info("登出成功 userId={}", principal.userId());
        auditLogService.record(principal.userId(), AuditLog.ACTION_AUTH_LOGOUT, "user", principal.userId(),
                Map.of(), true);
    }

    public UserVO currentUser(String userId) {
        User user = userService.findById(userId);
        if (user == null) {
            throw new BusinessException(ErrorCode.UNAUTHORIZED);
        }
        if (isDisabled(user)) {
            throw new BusinessException(ErrorCode.ACCOUNT_DISABLED);
        }
        return userService.toVo(user);
    }

    public UserVO register(RegisterRequest request) {
        if (!properties.auth().selfRegistrationEnabled()) {
            throw new BusinessException(ErrorCode.REGISTRATION_CLOSED);
        }
        String password = rsaCipher.decryptOrThrow(request.password());
        PasswordPolicy.validate(password);

        String username = normalize(request.username());
        String email = normalize(request.email());
        if (userService.existsByUsername(username)) {
            throw new BusinessException(ErrorCode.USER_EXISTS, "用户名已被占用");
        }
        if (userService.existsByEmail(email)) {
            throw new BusinessException(ErrorCode.USER_EXISTS, "邮箱已被注册");
        }

        User user = userService.createUser(
                username, email, password, request.nickname().trim(), UserService.ROLE_USER);
        log.info("注册成功 userId={} username={}", user.getId(), user.getUsername());
        return userService.toVo(user);
    }

    private boolean isDisabled(User user) {
        return user.getStatus() != null && user.getStatus() == UserService.STATUS_DISABLED;
    }

    private BusinessException lockedException(String account) {
        long seconds = loginAttemptService.remainingLock(account).toSeconds();
        long minutes = Math.max(1, (seconds + 59) / 60);
        return new BusinessException(ErrorCode.ACCOUNT_LOCKED, "账号已锁定，请 " + minutes + " 分钟后重试");
    }

    private String normalize(String value) {
        return value == null ? "" : value.trim().toLowerCase(Locale.ROOT);
    }

    /** 设备类型归一化：只接受 web/app，未知值一律归入 web，保证会话槽位键可控 */
    private String normalizeDeviceType(String deviceType) {
        return DEVICE_APP.equals(normalize(deviceType)) ? DEVICE_APP : DEVICE_WEB;
    }
}
