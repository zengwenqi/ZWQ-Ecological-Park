package com.agenthub.portal.admin;

import com.agenthub.portal.config.PortalProperties;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.Iterator;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.stereotype.Service;

/**
 * 后台独立账号：账号密码来自配置，登录后签发内存 token，浏览器只持有随机串。
 *
 * <p>不依赖 Redis，服务重启后需要重新登录，符合单人维护场景。</p>
 */
@Service
public class AdminSessionService {

    public static final String COOKIE_NAME = "portal_admin";

    private static final SecureRandom RANDOM = new SecureRandom();

    private final String username;
    private final String password;
    private final Duration ttl;
    private final Map<String, Instant> sessions = new ConcurrentHashMap<>();

    public AdminSessionService(PortalProperties properties) {
        this.username = properties.admin().username();
        this.password = properties.admin().password();
        this.ttl = Duration.ofHours(properties.admin().sessionHours());
    }

    /** 常数时间比较，避免通过响应时间猜测账号密码 */
    public boolean verify(String inputUser, String inputPass) {
        boolean userOk = MessageDigest.isEqual(
                username.getBytes(StandardCharsets.UTF_8),
                (inputUser == null ? "" : inputUser).getBytes(StandardCharsets.UTF_8));
        boolean passOk = MessageDigest.isEqual(
                password.getBytes(StandardCharsets.UTF_8),
                (inputPass == null ? "" : inputPass).getBytes(StandardCharsets.UTF_8));
        return userOk & passOk;
    }

    public String create() {
        String token = randomToken();
        sessions.put(token, Instant.now().plus(ttl));
        purgeExpired();
        return token;
    }

    public boolean valid(String token) {
        if (token == null || token.isBlank()) {
            return false;
        }
        Instant expiry = sessions.get(token);
        if (expiry == null) {
            return false;
        }
        if (expiry.isBefore(Instant.now())) {
            sessions.remove(token);
            return false;
        }
        return true;
    }

    public void invalidate(String token) {
        if (token != null) {
            sessions.remove(token);
        }
    }

    public Duration ttl() {
        return ttl;
    }

    public String username() {
        return username;
    }

    private void purgeExpired() {
        Instant now = Instant.now();
        Iterator<Map.Entry<String, Instant>> iterator = sessions.entrySet().iterator();
        while (iterator.hasNext()) {
            if (iterator.next().getValue().isBefore(now)) {
                iterator.remove();
            }
        }
    }

    private String randomToken() {
        byte[] bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }
}
