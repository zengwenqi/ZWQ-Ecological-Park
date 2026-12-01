package com.agenthub.knowledge.service;

import com.agenthub.common.error.BusinessException;
import com.agenthub.common.error.ErrorCode;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.time.Duration;

/**
 * 召回调试限流，契约 §10.5 规定 DEBUG 分类 10 次/分钟，超限返回 {@code 80006}。
 *
 * <p>使用按分钟分桶的计数器，键自然过期，避免滑动窗口的额外存储。</p>
 */
@Component
public class DebugRateLimiter {

    private static final int LIMIT_PER_MINUTE = 10;
    private static final String KEY_PREFIX = "agenthub:rate:debug:";
    private static final Duration WINDOW = Duration.ofMinutes(1);

    private final StringRedisTemplate redisTemplate;

    public DebugRateLimiter(StringRedisTemplate redisTemplate) {
        this.redisTemplate = redisTemplate;
    }

    public void acquire(String userId) {
        long bucket = System.currentTimeMillis() / WINDOW.toMillis();
        String key = KEY_PREFIX + userId + ":" + bucket;
        Long count = redisTemplate.opsForValue().increment(key);
        if (count != null && count == 1L) {
            redisTemplate.expire(key, WINDOW.plusSeconds(10));
        }
        if (count != null && count > LIMIT_PER_MINUTE) {
            throw new BusinessException(ErrorCode.DEBUG_RATE_LIMIT);
        }
    }
}
