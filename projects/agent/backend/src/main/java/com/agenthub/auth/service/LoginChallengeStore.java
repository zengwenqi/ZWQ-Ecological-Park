package com.agenthub.auth.service;

import com.agenthub.common.util.Ulid;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Duration;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 登录挑战状态存储（Redis）：新设备邮箱验证码挑战的短生命周期状态。
 *
 * <p>键 {@code agenthub:auth:login-challenge:{challengeId}}（哈希），TTL 5 分钟：
 * <ul>
 *   <li>创建时冻结登录环境（用户、设备、IP、归属地、rememberMe、设备类型），验证通过后
 *       服务端自举上下文完成登录，前端无需重复提交登录参数；</li>
 *   <li>仅存验证码 SHA-256 摘要，Redis 泄露无法还原验证码；</li>
 *   <li>验证成功立即删除（一次性使用），连续错 5 次作废。</li>
 * </ul></p>
 */
@Component
public class LoginChallengeStore {

    private static final String PREFIX = "agenthub:auth:login-challenge:";
    private static final Duration TTL = Duration.ofMinutes(5);
    private static final int MAX_ATTEMPTS = 5;

    private static final String FIELD_USER_ID = "userId";
    private static final String FIELD_DEVICE_ID = "deviceId";
    private static final String FIELD_DEVICE_NAME = "deviceName";
    private static final String FIELD_DEVICE_TYPE = "deviceType";
    private static final String FIELD_REMEMBER_ME = "rememberMe";
    private static final String FIELD_IP = "ip";
    private static final String FIELD_REGION = "region";
    private static final String FIELD_CODE_HASH = "codeHash";
    private static final String FIELD_ATTEMPTS = "attempts";

    /** 挑战上下文：创建时冻结的登录环境 */
    public record ChallengeContext(String userId, String deviceId, String deviceName,
                                    String deviceType, boolean rememberMe, String ip, String region) {
    }

    /** 挑战创建结果：challengeId 与原始验证码一一对应 */
    public record IssuedChallenge(String challengeId, String rawCode) {
    }

    public enum Status { OK, NOT_FOUND, WRONG, EXHAUSTED }

    /** 验证结果：仅 OK 时携带上下文 */
    public record Verification(Status status, ChallengeContext context) {
    }

    private final StringRedisTemplate redisTemplate;
    private final SecureRandom secureRandom = new SecureRandom();

    public LoginChallengeStore(StringRedisTemplate redisTemplate) {
        this.redisTemplate = redisTemplate;
    }

    public IssuedChallenge create(ChallengeContext context) {
        String challengeId = Ulid.generate();
        String rawCode = String.format("%06d", secureRandom.nextInt(1_000_000));
        Map<String, String> fields = new LinkedHashMap<>();
        fields.put(FIELD_USER_ID, context.userId());
        fields.put(FIELD_DEVICE_ID, context.deviceId());
        fields.put(FIELD_DEVICE_NAME, context.deviceName());
        fields.put(FIELD_DEVICE_TYPE, context.deviceType());
        fields.put(FIELD_REMEMBER_ME, Boolean.toString(context.rememberMe()));
        fields.put(FIELD_IP, context.ip());
        fields.put(FIELD_REGION, context.region());
        fields.put(FIELD_CODE_HASH, sha256(rawCode));
        fields.put(FIELD_ATTEMPTS, "0");
        String key = PREFIX + challengeId;
        redisTemplate.opsForHash().putAll(key, fields);
        redisTemplate.expire(key, TTL);
        return new IssuedChallenge(challengeId, rawCode);
    }

    public Verification verify(String challengeId, String code) {
        if (!StringUtils.hasText(challengeId) || !StringUtils.hasText(code)) {
            return new Verification(Status.NOT_FOUND, null);
        }
        String key = PREFIX + challengeId.trim();
        Map<Object, Object> entries = redisTemplate.opsForHash().entries(key);
        if (entries.isEmpty() || !entries.containsKey(FIELD_CODE_HASH)) {
            // 键过期或异常状态（HINCRBY 会在缺失键上重建无 TTL 的脏键），统一按失效处理
            redisTemplate.delete(key);
            return new Verification(Status.NOT_FOUND, null);
        }
        String normalized = code.trim();
        boolean wellFormed = normalized.length() == 6
                && normalized.chars().allMatch(Character::isDigit);
        String storedHash = String.valueOf(entries.get(FIELD_CODE_HASH));
        boolean matched = wellFormed && MessageDigest.isEqual(
                storedHash.getBytes(StandardCharsets.UTF_8),
                sha256(normalized).getBytes(StandardCharsets.UTF_8));
        if (!matched) {
            return wrongOrExhausted(key);
        }
        // 验证成功：立即消费（一次性），杜绝同一挑战重复兑换令牌
        redisTemplate.delete(key);
        ChallengeContext context = new ChallengeContext(
                String.valueOf(entries.get(FIELD_USER_ID)),
                String.valueOf(entries.get(FIELD_DEVICE_ID)),
                String.valueOf(entries.get(FIELD_DEVICE_NAME)),
                String.valueOf(entries.get(FIELD_DEVICE_TYPE)),
                "1".equals(String.valueOf(entries.get(FIELD_REMEMBER_ME))),
                String.valueOf(entries.get(FIELD_IP)),
                String.valueOf(entries.get(FIELD_REGION)));
        return new Verification(Status.OK, context);
    }

    /** 验证码作废：邮件发送失败或用户返回重新登录时，立即清除避免遗留可用挑战 */
    public void discard(String challengeId) {
        if (StringUtils.hasText(challengeId)) {
            redisTemplate.delete(PREFIX + challengeId.trim());
        }
    }

    private Verification wrongOrExhausted(String key) {
        Long attempts = redisTemplate.opsForHash().increment(key, FIELD_ATTEMPTS, 1L);
        if (attempts == null) {
            return new Verification(Status.NOT_FOUND, null);
        }
        // 键可能在读取后被过期清除，HINCRBY 会重建无 TTL 裸键：重挂 TTL 保证最终自动清理
        if (attempts == 1) {
            redisTemplate.expire(key, TTL);
        }
        if (attempts >= MAX_ATTEMPTS) {
            redisTemplate.delete(key);
            return new Verification(Status.EXHAUSTED, null);
        }
        return new Verification(Status.WRONG, null);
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
