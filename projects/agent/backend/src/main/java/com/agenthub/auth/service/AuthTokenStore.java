package com.agenthub.auth.service;

import org.springframework.data.redis.core.Cursor;
import org.springframework.data.redis.core.RedisCallback;
import org.springframework.data.redis.core.ScanOptions;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;

/**
 * Redis 令牌状态存储，键空间见 05 契约 §7：
 * <ul>
 *   <li>{@code agenthub:auth:refresh:{userId}:{jti}}：Refresh Token 白名单（哈希）</li>
 *   <li>{@code agenthub:auth:blacklist:{jti}}：Access Token 黑名单</li>
 *   <li>{@code agenthub:auth:session:{userId}:{deviceType}}：单会话登记（web/app 分槽位）</li>
 * </ul>
 *
 * <p>白名单与会话只保存令牌摘要，Redis 泄露时无法直接还原可用令牌。</p>
 *
 * <p>单会话策略：新登录时清掉该用户全部设备槽位，全域只保留最新一处登录，
 * 旧会话在下一个请求即被拒绝；槽位按设备类型划分，未来放宽为
 * 「PC 与手机各保留一个会话」时只需去掉全槽位清理。</p>
 */
@Component
public class AuthTokenStore {

    private static final String REFRESH_PREFIX = "agenthub:auth:refresh:";
    private static final String BLACKLIST_PREFIX = "agenthub:auth:blacklist:";
    private static final String SESSION_PREFIX = "agenthub:auth:session:";

    private static final String FIELD_TOKEN_HASH = "tokenHash";
    private static final String FIELD_ISSUED_AT = "issuedAt";
    private static final String FIELD_EXPIRES_AT = "expiresAt";

    private static final String FIELD_SESSION_ID = "sid";
    private static final String FIELD_DEVICE_TYPE = "deviceType";
    private static final String FIELD_IDLE_SECONDS = "idleSeconds";
    private static final String FIELD_ABSOLUTE_DEADLINE = "absoluteDeadline";

    /** 当前活跃会话信息：sid 用于互踢校验，idleSeconds 用于滑动续期，absoluteDeadline 为合规上限 */
    public record StoredSession(String sessionId, String deviceType, long idleSeconds, Instant absoluteDeadline) {
    }

    private final StringRedisTemplate redisTemplate;

    public AuthTokenStore(StringRedisTemplate redisTemplate) {
        this.redisTemplate = redisTemplate;
    }

    /**
     * 登记新会话：先清空该用户所有设备槽位（单会话互踢），再写入本次会话。
     *
     * <p>键 TTL 为空闲窗口，刷新时重置实现滑动续期；绝对上限存于字段内单独判定。</p>
     */
    public void saveSession(String userId, String sessionId, String deviceType, Duration idleTtl, Instant absoluteDeadline) {
        revokeAllSessions(userId);
        String key = sessionKey(userId, deviceType);
        redisTemplate.opsForHash().putAll(key, Map.of(
                FIELD_SESSION_ID, sessionId,
                FIELD_DEVICE_TYPE, deviceType,
                FIELD_IDLE_SECONDS, Long.toString(idleTtl.toSeconds()),
                FIELD_ABSOLUTE_DEADLINE, Long.toString(absoluteDeadline.toEpochMilli())));
        redisTemplate.expire(key, idleTtl);
    }

    /** 读取设备槽位的当前会话；不存在（未登录或被新登录顶替）返回 {@code null} */
    public StoredSession currentSession(String userId, String deviceType) {
        Map<Object, Object> entries = redisTemplate.opsForHash().entries(sessionKey(userId, deviceType));
        if (entries.isEmpty()) {
            return null;
        }
        return new StoredSession(
                String.valueOf(entries.get(FIELD_SESSION_ID)),
                String.valueOf(entries.get(FIELD_DEVICE_TYPE)),
                Long.parseLong(String.valueOf(entries.get(FIELD_IDLE_SECONDS))),
                Instant.ofEpochMilli(Long.parseLong(String.valueOf(entries.get(FIELD_ABSOLUTE_DEADLINE)))));
    }

    /** 轻量互踢校验：只取会话 ID，供每请求过滤器使用 */
    public String currentSessionId(String userId, String deviceType) {
        Object sid = redisTemplate.opsForHash().get(sessionKey(userId, deviceType), FIELD_SESSION_ID);
        return sid == null ? null : sid.toString();
    }

    /** 滑动续期：会话仍活跃时把空闲窗口重置为完整时长 */
    public void touchSession(String userId, String deviceType, Duration idleTtl) {
        redisTemplate.expire(sessionKey(userId, deviceType), idleTtl);
    }

    /** 登出时仅清理本人会话，被顶替的旧设备无法误删新会话 */
    public void deleteSessionIfMatch(String userId, String deviceType, String sessionId) {
        if (sessionId == null || deviceType == null) {
            return;
        }
        String key = sessionKey(userId, deviceType);
        Object sid = redisTemplate.opsForHash().get(key, FIELD_SESSION_ID);
        if (sid != null && MessageDigest.isEqual(
                sid.toString().getBytes(StandardCharsets.UTF_8),
                sessionId.getBytes(StandardCharsets.UTF_8))) {
            redisTemplate.delete(key);
        }
    }

    /** 使用 SCAN 清理该用户全部设备槽位的会话 */
    public void revokeAllSessions(String userId) {
        deleteByScan(SESSION_PREFIX + userId + ":*");
    }

    public void saveRefreshToken(String userId, String jti, String token, Duration ttl) {
        String key = refreshKey(userId, jti);
        Instant now = Instant.now();
        Map<String, String> values = Map.of(
                FIELD_TOKEN_HASH, sha256(token),
                FIELD_ISSUED_AT, Long.toString(now.toEpochMilli()),
                FIELD_EXPIRES_AT, Long.toString(now.plus(ttl).toEpochMilli()));
        redisTemplate.opsForHash().putAll(key, values);
        redisTemplate.expire(key, ttl);
    }

    /**
     * 校验并消费 Refresh Token：仅当摘要匹配且删除成功时返回 true，
     * 借此保证轮换的原子性，重放旧令牌会得到 10006。
     */
    public boolean consumeRefreshToken(String userId, String jti, String token) {
        String key = refreshKey(userId, jti);
        Object storedHash = redisTemplate.opsForHash().get(key, FIELD_TOKEN_HASH);
        if (storedHash == null) {
            return false;
        }
        boolean matched = MessageDigest.isEqual(
                storedHash.toString().getBytes(StandardCharsets.UTF_8),
                sha256(token).getBytes(StandardCharsets.UTF_8));
        return matched && Boolean.TRUE.equals(redisTemplate.delete(key));
    }

    public void revokeRefreshToken(String userId, String jti) {
        redisTemplate.delete(refreshKey(userId, jti));
    }

    /**
     * 使用 SCAN 清理该用户全部设备的 Refresh Token，避免 KEYS 阻塞 Redis。
     */
    public void revokeAllRefreshTokens(String userId) {
        deleteByScan(REFRESH_PREFIX + userId + ":*");
    }

    public void blacklistAccessToken(String jti, Duration ttl) {
        if (!StringUtils.hasText(jti) || ttl == null || ttl.isZero() || ttl.isNegative()) {
            return;
        }
        redisTemplate.opsForValue().set(BLACKLIST_PREFIX + jti, "1", ttl);
    }

    public boolean isAccessTokenBlacklisted(String jti) {
        return StringUtils.hasText(jti) && Boolean.TRUE.equals(redisTemplate.hasKey(BLACKLIST_PREFIX + jti));
    }

    private String refreshKey(String userId, String jti) {
        return REFRESH_PREFIX + userId + ":" + jti;
    }

    private String sessionKey(String userId, String deviceType) {
        return SESSION_PREFIX + userId + ":" + deviceType;
    }

    /** 按模式 SCAN 删除匹配键，避免 KEYS 阻塞 Redis */
    private void deleteByScan(String pattern) {
        ScanOptions options = ScanOptions.scanOptions()
                .match(pattern)
                .count(200)
                .build();
        List<String> keys = redisTemplate.execute((RedisCallback<List<String>>) connection -> {
            List<String> found = new ArrayList<>();
            try (Cursor<byte[]> cursor = connection.keyCommands().scan(options)) {
                while (cursor.hasNext()) {
                    found.add(new String(cursor.next(), StandardCharsets.UTF_8));
                }
            }
            return found;
        });
        if (keys != null && !keys.isEmpty()) {
            redisTemplate.delete(keys);
        }
    }

    private String sha256(String value) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("当前 JVM 不支持 SHA-256", ex);
        }
    }
}
