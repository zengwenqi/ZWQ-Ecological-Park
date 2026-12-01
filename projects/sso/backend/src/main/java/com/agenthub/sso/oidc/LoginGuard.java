package com.agenthub.sso.oidc;

import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.time.Duration;

/**
 * 登录失败节流：按账号计数，连续 5 次锁 5 分钟。
 *
 * <p>统一身份是所有站点的入口，暴力破解的成本必须在这里抬高。
 * 计数只存在 Redis，不写库，重启清零也不影响正常用户。</p>
 */
@Component
public class LoginGuard {

    private static final int MAX_FAILURES = 5;
    private static final Duration LOCK = Duration.ofMinutes(5);
    private static final String PREFIX = "agenthub:sso:fail:";

    private final StringRedisTemplate redis;

    public LoginGuard(StringRedisTemplate redis) {
        this.redis = redis;
    }

    public boolean locked(String account) {
        String value = redis.opsForValue().get(key(account));
        return value != null && Integer.parseInt(value) >= MAX_FAILURES;
    }

    public int recordFailure(String account) {
        Long count = redis.opsForValue().increment(key(account));
        if (count != null && count == 1L) {
            redis.expire(key(account), LOCK);
        }
        return count == null ? 0 : count.intValue();
    }

    public void reset(String account) {
        redis.delete(key(account));
    }

    private String key(String account) {
        return PREFIX + account.trim().toLowerCase(java.util.Locale.ROOT);
    }
}
