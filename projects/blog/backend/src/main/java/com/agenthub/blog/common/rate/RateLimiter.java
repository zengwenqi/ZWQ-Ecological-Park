package com.agenthub.blog.common.rate;

import com.agenthub.blog.common.error.RateLimitedException;
import java.time.Duration;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Component;

/**
 * 基于 Redis 的固定窗口限流：INCR + PEXPIRE 原子执行，按「动作 + 维度 + 标识」计数。
 *
 * <p>Redis 不可用时放行并记警告，避免互动区因缓存层故障整体不可写。</p>
 */
@Component
public class RateLimiter {

    private static final Logger log = LoggerFactory.getLogger(RateLimiter.class);

    private static final DefaultRedisScript<Long> SCRIPT = new DefaultRedisScript<>("""
            local current = redis.call('INCR', KEYS[1])
            if current == 1 then
              redis.call('PEXPIRE', KEYS[1], ARGV[1])
            end
            return current
            """, Long.class);

    private final StringRedisTemplate redis;

    public RateLimiter(StringRedisTemplate redis) {
        this.redis = redis;
    }

    /**
     * 超过阈值时抛出 {@link RateLimitedException}。
     *
     * @param action  动作，如 comment / barrage / like / moment
     * @param scope   限流维度，如 visitor / ip
     * @param id      维度取值
     * @param limit   窗口内允许的次数
     * @param window  窗口长度
     * @param message 超限提示
     */
    public void check(String action, String scope, String id, int limit, Duration window, String message) {
        if (id == null || id.isBlank()) {
            return;
        }
        String key = "blog:rate:" + action + ":" + scope + ":" + id;
        Long current;
        try {
            current = redis.execute(SCRIPT, List.of(key), String.valueOf(window.toMillis()));
        } catch (RuntimeException ex) {
            log.warn("Redis 限流不可用，跳过 {}:{} 检查：{}", action, scope, ex.getMessage());
            return;
        }
        if (current != null && current > limit) {
            throw new RateLimitedException(message);
        }
    }
}
