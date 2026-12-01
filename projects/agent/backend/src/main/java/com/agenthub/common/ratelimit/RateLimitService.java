package com.agenthub.common.ratelimit;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.List;

/**
 * 固定窗口限流计数，契约见 05 §10.5。
 *
 * <p>键按「分类 + 窗口起点 + 作用域」拼装，Lua 原子完成「自增 + 首次设置过期」，
 * 避免 INCR 与 EXPIRE 分两步时残留永久键。Redis 不可用时放行，保证缓存故障不阻断业务。</p>
 */
@Component
public class RateLimitService {

    private static final Logger log = LoggerFactory.getLogger(RateLimitService.class);

    private static final long WINDOW_SECONDS = 60;
    private static final String KEY_PREFIX = "agenthub:ratelimit:";

    private static final DefaultRedisScript<Long> HIT = new DefaultRedisScript<>("""
            local current = redis.call('INCR', KEYS[1])
            if current == 1 then
              redis.call('EXPIRE', KEYS[1], ARGV[1])
            end
            return current
            """, Long.class);

    private final StringRedisTemplate redisTemplate;

    public RateLimitService(StringRedisTemplate redisTemplate) {
        this.redisTemplate = redisTemplate;
    }

    public Decision hit(String category, String scope, int limit) {
        long now = Instant.now().getEpochSecond();
        long windowStart = now - Math.floorMod(now, WINDOW_SECONDS);
        long resetAt = windowStart + WINDOW_SECONDS;
        if (limit <= 0) {
            return new Decision(true, limit, 0, resetAt, 0);
        }
        String key = KEY_PREFIX + category + ":" + windowStart + ":" + scope;
        try {
            Long count = redisTemplate.execute(HIT, List.of(key), String.valueOf(WINDOW_SECONDS * 2));
            long used = count == null ? 0 : count;
            int remaining = (int) Math.max(0, limit - used);
            long retryAfter = Math.max(1, resetAt - now);
            return new Decision(used <= limit, limit, remaining, resetAt, retryAfter);
        } catch (RuntimeException ex) {
            log.warn("限流计数不可用，按降级策略放行 category={} error={}", category, ex.getMessage());
            return new Decision(true, limit, limit, resetAt, 0);
        }
    }

    /**
     * @param retryAfterSeconds 距离窗口重置的秒数，用于 {@code Retry-After} 与响应体
     */
    public record Decision(boolean allowed, int limit, int remaining, long resetAt, long retryAfterSeconds) {
    }
}
