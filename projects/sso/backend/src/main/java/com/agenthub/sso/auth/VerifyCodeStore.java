package com.agenthub.sso.auth;

import com.agenthub.sso.common.ApiException;
import com.agenthub.sso.common.Crypto;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.Locale;
import java.util.concurrent.ThreadLocalRandom;

/**
 * 邮箱验证码：注册与找回密码各自使用独立的 Redis 命名空间，互不覆盖。
 *
 * <p>码存 Redis，10 分钟有效、一次性使用；同一邮箱 60 秒只能发一次，
 * 校验失败累计 5 次即作废，避免拿验证码接口当枚举器。</p>
 */
@Component
public class VerifyCodeStore {

    private static final Duration TTL = Duration.ofMinutes(10);
    private static final Duration COOLDOWN = Duration.ofSeconds(60);
    private static final int MAX_ATTEMPTS = 5;

    /** 注册验证码命名空间 */
    private static final String REGISTER = "verify";
    /** 找回密码验证码命名空间，与注册码隔离 */
    private static final String RESET = "reset";

    private static final String PREFIX = "agenthub:sso:";

    private final StringRedisTemplate redis;

    public VerifyCodeStore(StringRedisTemplate redis) {
        this.redis = redis;
    }

    public record Issued(String code, boolean reused) {
    }

    /** 注册验证码 */
    public Issued issue(String email) {
        return issue(REGISTER, email);
    }

    public void verify(String email, String code) {
        verify(REGISTER, email, code);
    }

    /** 找回密码验证码 */
    public Issued issueReset(String email) {
        return issue(RESET, email);
    }

    public void verifyReset(String email, String code) {
        verify(RESET, email, code);
    }

    private Issued issue(String scope, String email) {
        String normalized = email.trim().toLowerCase(Locale.ROOT);
        String cooldownKey = PREFIX + scope + ":cool:" + normalized;
        if (Boolean.TRUE.equals(redis.hasKey(cooldownKey))) {
            throw ApiException.tooManyRequests("验证码刚刚发过，请 60 秒后再试");
        }
        String code = String.format("%06d", ThreadLocalRandom.current().nextInt(1_000_000));
        redis.opsForValue().set(PREFIX + scope + ":code:" + normalized, code, TTL);
        redis.delete(PREFIX + scope + ":try:" + normalized);
        redis.opsForValue().set(cooldownKey, "1", COOLDOWN);
        return new Issued(code, false);
    }

    private void verify(String scope, String email, String code) {
        String normalized = email.trim().toLowerCase(Locale.ROOT);
        String key = PREFIX + scope + ":code:" + normalized;
        String expected = redis.opsForValue().get(key);
        if (expected == null) {
            throw ApiException.badRequest("验证码已过期，请重新获取");
        }
        if (code == null || !Crypto.constantTimeEquals(expected, code.trim())) {
            String attemptKey = PREFIX + scope + ":try:" + normalized;
            Long attempts = redis.opsForValue().increment(attemptKey);
            if (attempts != null && attempts >= MAX_ATTEMPTS) {
                redis.delete(key);
                redis.delete(attemptKey);
                throw ApiException.badRequest("验证码错误次数过多，请重新获取");
            }
            throw ApiException.badRequest("验证码不正确");
        }
        redis.delete(key);
        redis.delete(PREFIX + scope + ":try:" + normalized);
    }
}
