package com.agenthub.portal.auth;

import com.agenthub.portal.common.error.ApiException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

/**
 * 服务端会话：Redis 存 {@code portal:sid:<sid>}，浏览器只持有随机 sid。
 *
 * <p>Redis 故障只影响登录态，公开内容照常返回。</p>
 */
@Service
public class PortalSessionService {

    private static final String KEY_PREFIX = "portal:sid:";
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final Duration TOUCH_AFTER = Duration.ofHours(1);
    private static final Duration TOUCH_WINDOW = Duration.ofDays(6);

    private final StringRedisTemplate redis;
    private final ObjectMapper mapper;
    private final PortalOidcProperties properties;

    public PortalSessionService(StringRedisTemplate redis, ObjectMapper mapper, PortalOidcProperties properties) {
        this.redis = redis;
        this.mapper = mapper;
        this.properties = properties;
    }

    public record Session(String sub, String username, String nickname, String avatar, String role,
                          Instant createdAt, Instant lastSeenAt) {
    }

    public String create(OidcClientService.Identity identity) {
        String sid = randomToken();
        Instant now = Instant.now();
        Session session = new Session(identity.sub(), identity.username(), identity.nickname(),
                identity.avatar(), identity.role(), now, now);
        write(sid, session);
        return sid;
    }

    /** 读取会话；剩余不足 6 天且距上次顺延超过 1 小时时续期 */
    public Session find(String sid) {
        if (sid == null || sid.isBlank()) {
            return null;
        }
        String json;
        try {
            json = redis.opsForValue().get(KEY_PREFIX + sid);
        } catch (Exception ex) {
            throw ApiException.serviceUnavailable(50302, "登录服务暂时不可用");
        }
        if (json == null) {
            return null;
        }
        Session session;
        try {
            session = mapper.readValue(json, Session.class);
        } catch (Exception ex) {
            delete(sid);
            return null;
        }
        Instant now = Instant.now();
        Duration remaining = Duration.between(now, session.lastSeenAt().plus(properties.sessionTtl()));
        if (remaining.compareTo(TOUCH_WINDOW) < 0
                && Duration.between(session.lastSeenAt(), now).compareTo(TOUCH_AFTER) >= 0) {
            Session renewed = new Session(session.sub(), session.username(), session.nickname(),
                    session.avatar(), session.role(), session.createdAt(), now);
            write(sid, renewed);
            return renewed;
        }
        return session;
    }

    public void delete(String sid) {
        if (sid == null || sid.isBlank()) {
            return;
        }
        try {
            redis.delete(KEY_PREFIX + sid);
        } catch (Exception ex) {
            throw ApiException.serviceUnavailable(50302, "登录服务暂时不可用");
        }
    }

    public Duration ttl() {
        return properties.sessionTtl();
    }

    private void write(String sid, Session session) {
        try {
            redis.opsForValue().set(KEY_PREFIX + sid, mapper.writeValueAsString(session), properties.sessionTtl());
        } catch (Exception ex) {
            throw ApiException.serviceUnavailable(50302, "登录服务暂时不可用");
        }
    }

    private String randomToken() {
        byte[] bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }
}
