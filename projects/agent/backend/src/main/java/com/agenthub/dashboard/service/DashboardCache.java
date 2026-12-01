package com.agenthub.dashboard.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.time.Duration;

/**
 * 看板聚合缓存，键 {@code agenthub:metric:cache:{name}}，TTL 300 秒（契约 05 §7.1）。
 *
 * <p>Redis 不可用时直接穿透回源数据库，不影响看板可用性。</p>
 */
@Component
public class DashboardCache {

    private static final Logger log = LoggerFactory.getLogger(DashboardCache.class);

    private static final String KEY_PREFIX = "agenthub:metric:cache:";
    private static final Duration TTL = Duration.ofSeconds(300);

    private final StringRedisTemplate redisTemplate;
    private final ObjectMapper objectMapper;

    public DashboardCache(StringRedisTemplate redisTemplate, ObjectMapper objectMapper) {
        this.redisTemplate = redisTemplate;
        this.objectMapper = objectMapper;
    }

    public <T> T get(String name, Class<T> type) {
        try {
            String value = redisTemplate.opsForValue().get(key(name));
            return value == null ? null : objectMapper.readValue(value, type);
        } catch (Exception ex) {
            log.debug("看板缓存读取失败 name={} error={}", name, ex.getMessage());
            return null;
        }
    }

    public void put(String name, Object value) {
        try {
            redisTemplate.opsForValue().set(key(name), objectMapper.writeValueAsString(value), TTL);
        } catch (Exception ex) {
            log.debug("看板缓存写入失败 name={} error={}", name, ex.getMessage());
        }
    }

    private static String key(String name) {
        return KEY_PREFIX + name;
    }
}
