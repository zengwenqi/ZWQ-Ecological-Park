package com.agenthub.auth.service;

import com.agenthub.auth.entity.PasswordResetToken;
import com.agenthub.auth.mapper.PasswordResetTokenMapper;
import com.agenthub.common.crypto.RsaCipher;
import com.agenthub.common.error.BusinessException;
import com.agenthub.common.error.ErrorCode;
import com.agenthub.common.util.Ulid;
import com.agenthub.notification.NotificationService;
import com.agenthub.user.entity.User;
import com.agenthub.user.service.UserService;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Locale;

/**
 * 忘记密码：签发一次性重置令牌并完成密码重置，契约见 05 §12.1 A-10 / A-11。
 *
 * <p>令牌通过 {@link PasswordResetMailer} 投递；未配置 SMTP 时降级为服务端日志输出。
 * 接口恒返回成功，避免通过响应差异枚举已注册邮箱。</p>
 */
@Service
public class PasswordResetService {

    private static final Logger log = LoggerFactory.getLogger(PasswordResetService.class);

    /** 重置令牌有效期 */
    static final Duration TOKEN_TTL = Duration.ofMinutes(30);
    private static final int TOKEN_BYTES = 32;

    private final PasswordResetTokenMapper tokenMapper;
    private final UserService userService;
    private final AuthTokenStore tokenStore;
    private final PasswordEncoder passwordEncoder;
    private final NotificationService notificationService;
    private final PasswordResetMailer mailer;
    private final RsaCipher rsaCipher;
    private final SecureRandom random = new SecureRandom();

    public PasswordResetService(PasswordResetTokenMapper tokenMapper,
                                UserService userService,
                                AuthTokenStore tokenStore,
                                PasswordEncoder passwordEncoder,
                                NotificationService notificationService,
                                PasswordResetMailer mailer,
                                RsaCipher rsaCipher) {
        this.tokenMapper = tokenMapper;
        this.userService = userService;
        this.tokenStore = tokenStore;
        this.passwordEncoder = passwordEncoder;
        this.notificationService = notificationService;
        this.mailer = mailer;
        this.rsaCipher = rsaCipher;
    }

    /**
     * 申请重置令牌；无论邮箱是否存在都不抛出业务异常。
     */
    @Transactional
    public void request(String email) {
        String account = email == null ? "" : email.trim().toLowerCase(Locale.ROOT);
        User user = userService.findByEmail(account);
        if (user == null) {
            log.info("忘记密码申请忽略未知邮箱 email={}", account);
            return;
        }

        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        tokenMapper.deleteExpired(now);

        String rawToken = randomToken();
        PasswordResetToken token = new PasswordResetToken();
        token.setId(Ulid.generate());
        token.setUserId(user.getId());
        token.setTokenHash(hash(rawToken));
        token.setExpiresAt(now.plus(TOKEN_TTL));
        token.setCreatedAt(now);
        tokenMapper.insert(token);

        boolean sent = mailer.send(user, rawToken);
        log.info("密码重置令牌已签发 userId={} expiresIn={}min channel={}",
                user.getId(), TOKEN_TTL.toMinutes(), sent ? "email" : "log");
    }

    /**
     * 校验令牌并重置密码，成功后吊销该用户全部 Refresh Token。
     */
    @Transactional
    public void confirm(String rawToken, String newPassword) {
        if (rawToken == null || rawToken.isBlank()) {
            throw new BusinessException(ErrorCode.RESET_TOKEN_INVALID);
        }
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        PasswordResetToken token = tokenMapper.selectOne(Wrappers.<PasswordResetToken>lambdaQuery()
                .eq(PasswordResetToken::getTokenHash, hash(rawToken.trim()))
                .last("limit 1"));
        if (token == null || token.getUsedAt() != null || token.getExpiresAt().isBefore(now)) {
            throw new BusinessException(ErrorCode.RESET_TOKEN_INVALID);
        }

        // 前端 RSA 分段加密传输：令牌校验通过后解密新密码
        newPassword = rsaCipher.decryptOrThrow(newPassword);
        PasswordPolicy.validate(newPassword);
        userService.updatePasswordHash(token.getUserId(), passwordEncoder.encode(newPassword));

        PasswordResetToken patch = new PasswordResetToken();
        patch.setId(token.getId());
        patch.setUsedAt(now);
        tokenMapper.updateById(patch);
        tokenMapper.delete(Wrappers.<PasswordResetToken>lambdaQuery()
                .eq(PasswordResetToken::getUserId, token.getUserId())
                .isNull(PasswordResetToken::getUsedAt));

        tokenStore.revokeAllRefreshTokens(token.getUserId());
        notificationService.notifyPasswordReset(token.getUserId());
        log.info("密码重置成功 userId={}，已吊销全部会话", token.getUserId());
    }

    private String randomToken() {
        byte[] bytes = new byte[TOKEN_BYTES];
        random.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    static String hash(String rawToken) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(rawToken.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 不可用", ex);
        }
    }
}
