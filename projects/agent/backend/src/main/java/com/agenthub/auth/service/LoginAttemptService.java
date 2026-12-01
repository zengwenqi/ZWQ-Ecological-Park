package com.agenthub.auth.service;

import com.agenthub.config.AppProperties;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.concurrent.TimeUnit;

/**
 * 登录失败计数：{@code agenthub:auth:fail:{account}}，默认 5 次失败锁定 15 分钟。
 */
@Component
public class LoginAttemptService {

    private static final String KEY_PREFIX = "agenthub:auth:fail:";

    private final StringRedisTemplate redisTemplate;
    private final AppProperties properties;

    public LoginAttemptService(StringRedisTemplate redisTemplate, AppProperties properties) {
        this.redisTemplate = redisTemplate;
        this.properties = properties;
    }

    public boolean isLocked(String account) {
        return failures(account) >= properties.auth().maxLoginFailures();
    }

    public long failures(String account) {
        String value = redisTemplate.opsForValue().get(key(account));
        if (value == null) {
            return 0L;
        }
        try {
            return Long.parseLong(value);
        } catch (NumberFormatException ex) {
            return 0L;
        }
    }

    public void recordFailure(String account) {
        Long count = redisTemplate.opsForValue().increment(key(account));
        if (count == null) {
            return;
        }
        Duration lockDuration = properties.auth().lockDuration();
        if (count == 1L) {
            // 首次失败开始计时
            redisTemplate.expire(key(account), lockDuration);
        } else if (count >= properties.auth().maxLoginFailures()) {
            // 达到阈值后重新计时，避免临界时刻锁定立刻过期
            redisTemplate.expire(key(account), lockDuration);
        }
    }

    public Duration remainingLock(String account) {
        Long seconds = redisTemplate.getExpire(key(account), TimeUnit.SECONDS);
        return seconds == null || seconds <= 0 ? Duration.ZERO : Duration.ofSeconds(seconds);
    }

    public void reset(String account) {
        redisTemplate.delete(key(account));
    }

    private String key(String account) {
        return KEY_PREFIX + account;
    }
}
