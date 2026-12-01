package com.agenthub.sso.oidc;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.security.SecureRandom;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Set;
import java.util.concurrent.TimeUnit;

/**
 * OIDC 运行期状态：授权请求、一次性授权码、SSO 会话。
 *
 * <p>只存 Redis 不落库：这些都是分钟级数据，重启即失效符合预期。
 * 授权码与 PKCE 绑定，换令牌时原子删除，天然不可重放。</p>
 */
@Component
public class OidcStore {

    private static final String PENDING_PREFIX = "agenthub:sso:pending:";
    private static final String CODE_PREFIX = "agenthub:sso:code:";
    private static final String SSO_PREFIX = "agenthub:sso:session:";
    private static final String REFRESH_PREFIX = "agenthub:sso:refresh:";
    private static final String USER_SESSIONS_PREFIX = "agenthub:sso:user-sessions:";

    private static final SecureRandom RANDOM = new SecureRandom();

    private final StringRedisTemplate redis;
    private final ObjectMapper mapper;
    private final OidcProperties properties;

    /** 已校验过的授权请求，登录页往返期间暂存 */
    public record Pending(String clientId,
                          String clientName,
                          String redirectUri,
                          String state,
                          String nonce,
                          String scope,
                          String codeChallenge,
                          String codeChallengeMethod,
                          String prompt,
                          String loginHint) {
    }

    /** 一次性授权码：换令牌时必须逐项核对 */
    public record Code(String clientId,
                       String redirectUri,
                       String userId,
                       String username,
                       String role,
                       String sid,
                       String deviceType,
                       boolean rememberMe,
                       String nonce,
                       String scope,
                       String codeChallenge,
                       String codeChallengeMethod,
                       long authTime) {
    }

    /** 统一登录会话：同一浏览器在多个 RP 之间共享 */
    public record Sso(String sid,
                      String userId,
                      String username,
                      String role,
                      String deviceType,
                      boolean rememberMe,
                      long authTime) {
    }

    public OidcStore(StringRedisTemplate redis, ObjectMapper mapper, OidcProperties properties) {
        this.redis = redis;
        this.mapper = mapper;
        this.properties = properties;
    }

    public void savePending(String requestId, Pending pending) {
        write(PENDING_PREFIX + requestId, pending, properties.pendingTtl());
    }

    public Pending findPending(String requestId) {
        return read(PENDING_PREFIX + requestId, Pending.class);
    }

    public void deletePending(String requestId) {
        redis.delete(PENDING_PREFIX + requestId);
    }

    public String createCode(Code code) {
        String value = randomToken();
        write(CODE_PREFIX + value, code, properties.codeTtl());
        return value;
    }

    /** 原子取出并删除：同一授权码只能换一次令牌 */
    public Code consumeCode(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        String json = redis.opsForValue().getAndDelete(CODE_PREFIX + value);
        return parse(json, Code.class);
    }

    public void saveSso(String sid, Sso sso) {
        write(SSO_PREFIX + sid, sso, properties.ssoTtl());
    }

    public Sso findSso(String sid) {
        if (sid == null || sid.isBlank()) {
            return null;
        }
        Sso sso = read(SSO_PREFIX + sid, Sso.class);
        if (sso != null) {
            // 滑动续期：持续使用不会被中途踢出
            redis.expire(SSO_PREFIX + sid, properties.ssoTtl());
        }
        return sso;
    }

    public void deleteSso(String sid) {
        if (sid != null && !sid.isBlank()) {
            redis.delete(SSO_PREFIX + sid);
        }
    }

    /** 剩余有效期（秒）：滑动续期后的真实值，账号中心用来展示授权码到期时间 */
    public long ttlSeconds(String sid) {
        if (sid == null || sid.isBlank()) {
            return -1;
        }
        Long ttl = redis.getExpire(SSO_PREFIX + sid, TimeUnit.SECONDS);
        return ttl == null ? -1 : ttl;
    }

    /** 按用户维护会话索引，账号中心才能列出「登录设备」并逐个下线 */
    public void indexSession(String userId, String sid) {
        if (userId == null || sid == null) {
            return;
        }
        String key = USER_SESSIONS_PREFIX + userId;
        redis.opsForSet().add(key, sid);
        redis.expire(key, properties.ssoTtl());
    }

    public void unindexSession(String userId, String sid) {
        if (userId == null || sid == null) {
            return;
        }
        redis.opsForSet().remove(USER_SESSIONS_PREFIX + userId, sid);
    }

    public List<String> sessionIds(String userId) {
        if (userId == null) {
            return List.of();
        }
        Set<String> members = redis.opsForSet().members(USER_SESSIONS_PREFIX + userId);
        return members == null ? List.of() : new ArrayList<>(members);
    }

    /** 刷新令牌白名单：登出或轮换后旧 jti 立即失效 */
    public void saveRefresh(String jti, String userId, Duration ttl) {
        redis.opsForValue().set(REFRESH_PREFIX + jti, userId, ttl);
    }

    public boolean consumeRefresh(String jti) {
        if (jti == null || jti.isBlank()) {
            return false;
        }
        return Boolean.TRUE.equals(redis.delete(REFRESH_PREFIX + jti));
    }

    public static String randomToken() {
        byte[] bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    private void write(String key, Object value, Duration ttl) {
        try {
            redis.opsForValue().set(key, mapper.writeValueAsString(value), ttl);
        } catch (Exception ex) {
            throw new IllegalStateException("OIDC 状态写入失败", ex);
        }
    }

    private <T> T read(String key, Class<T> type) {
        try {
            return parse(redis.opsForValue().get(key), type);
        } catch (Exception ex) {
            throw new IllegalStateException("OIDC 状态读取失败", ex);
        }
    }

    private <T> T parse(String json, Class<T> type) {
        if (json == null || json.isBlank()) {
            return null;
        }
        try {
            return mapper.readValue(json, type);
        } catch (Exception ex) {
            return null;
        }
    }
}
