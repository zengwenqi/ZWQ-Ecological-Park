package com.agenthub.chat.stream;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * 并发回答限流，键 {@code agenthub:quota:concurrent:{userId}}，阈值 3（契约 §7、§12.2）。
 *
 * <p>用 Lua 原子完成“自增 + 首次设置过期 + 超限回退”，避免 INCR 与 EXPIRE 分两步时残留死键。
 * Redis 不可用时放行（80004 降级），避免缓存故障阻断对话。</p>
 */
@Component
public class StreamGuard {

    private static final Logger log = LoggerFactory.getLogger(StreamGuard.class);

    private static final int MAX_CONCURRENT = 3;
    private static final int TTL_SECONDS = 180;
    private static final String KEY_PREFIX = "agenthub:quota:concurrent:";

    private static final DefaultRedisScript<Long> ACQUIRE = new DefaultRedisScript<>("""
            local current = redis.call('INCR', KEYS[1])
            if current == 1 then
              redis.call('EXPIRE', KEYS[1], ARGV[2])
            end
            if current > tonumber(ARGV[1]) then
              redis.call('DECR', KEYS[1])
              return 0
            end
            return 1
            """, Long.class);

    private static final DefaultRedisScript<Long> RELEASE = new DefaultRedisScript<>("""
            local current = redis.call('DECR', KEYS[1])
            if current < 0 then
              redis.call('SET', KEYS[1], 0, 'EX', ARGV[1])
              return 0
            end
            return current
            """, Long.class);

    private final StringRedisTemplate redisTemplate;

    public StreamGuard(StringRedisTemplate redisTemplate) {
        this.redisTemplate = redisTemplate;
    }

    public boolean tryAcquire(String userId) {
        try {
            Long result = redisTemplate.execute(ACQUIRE, List.of(key(userId)),
                    String.valueOf(MAX_CONCURRENT), String.valueOf(TTL_SECONDS));
            return result != null && result == 1L;
        } catch (RuntimeException ex) {
            log.warn("并发计数不可用，按降级策略放行 userId={} error={}", userId, ex.getMessage());
            return true;
        }
    }

    public void release(String userId) {
        try {
            redisTemplate.execute(RELEASE, List.of(key(userId)), String.valueOf(TTL_SECONDS));
        } catch (RuntimeException ex) {
            log.warn("并发计数释放失败 userId={} error={}", userId, ex.getMessage());
        }
    }

    private String key(String userId) {
        return KEY_PREFIX + userId;
    }
}
