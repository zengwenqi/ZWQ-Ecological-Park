package com.agenthub.chat.stream;

import com.agenthub.common.error.BusinessException;
import com.agenthub.common.error.ErrorCode;
import com.agenthub.notification.NotificationService;
import com.agenthub.system.SystemAlertSettingService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.Map;

/**
 * 每日 token 配额，键 {@code agenthub:quota:daily:{userId}:{yyyyMMdd}}（契约 §7）。
 *
 * <p>配额为软限制：读取失败时放行，写入失败只记录日志，不影响本轮回答。</p>
 */
@Component
public class UsageQuotaService {

    private static final Logger log = LoggerFactory.getLogger(UsageQuotaService.class);

    private static final String KEY_PREFIX = "agenthub:quota:daily:";
    /** N-2：配额预警去重键，每日仅提醒一次 */
    private static final String WARN_KEY_PREFIX = "agenthub:quota:warn:";
    /** N-2：达到 80% 触发预警 */
    private static final long WARN_PERCENT = 80;
    /** 当日用量实时展示键，契约 05 §7.1 */
    private static final String TODAY_KEY_PREFIX = "agenthub:usage:today:";
    private static final Duration TTL = Duration.ofHours(25);
    private static final Duration TODAY_TTL = Duration.ofHours(48);
    private static final DateTimeFormatter DAY = DateTimeFormatter.BASIC_ISO_DATE;
    private static final java.time.ZoneOffset EAST8 = java.time.ZoneOffset.ofHours(8);
    private static final String FIELD_INPUT = "inputTokens";
    private static final String FIELD_OUTPUT = "outputTokens";
    private static final String FIELD_REQUESTS = "requests";

    private final StringRedisTemplate redisTemplate;
    private final NotificationService notificationService;
    private final SystemAlertSettingService alertSettingService;

    public UsageQuotaService(StringRedisTemplate redisTemplate,
                             NotificationService notificationService,
                             SystemAlertSettingService alertSettingService) {
        this.redisTemplate = redisTemplate;
        this.notificationService = notificationService;
        this.alertSettingService = alertSettingService;
    }

    public void ensureAvailable(String userId, int dailyQuota) {
        if (dailyQuota <= 0) {
            return;
        }
        try {
            Map<Object, Object> usage = redisTemplate.opsForHash().entries(key(userId));
            long used = parse(usage.get(FIELD_INPUT)) + parse(usage.get(FIELD_OUTPUT));
            if (used >= dailyQuota) {
                notificationService.notifyQuotaExhausted(userId, dailyQuota);
                throw new BusinessException(ErrorCode.DAILY_QUOTA_EXHAUSTED);
            }
            if (used * 100 >= (long) dailyQuota * WARN_PERCENT) {
                warnOnce(userId, used, dailyQuota);
            }
        } catch (BusinessException ex) {
            throw ex;
        } catch (RuntimeException ex) {
            log.warn("配额读取失败，按降级策略放行 userId={} error={}", userId, ex.getMessage());
        }
    }

    /**
     * 预警每日只发一次：用 Redis SETNX 抢占当日标记，失败只记录日志。
     */
    private void warnOnce(String userId, long used, int dailyQuota) {
        try {
            String warnKey = WARN_KEY_PREFIX + userId + ":" + LocalDate.now(EAST8).format(DAY);
            Boolean first = redisTemplate.opsForValue().setIfAbsent(warnKey, "1", TTL);
            if (Boolean.TRUE.equals(first)) {
                notificationService.notifyQuotaWarning(userId, used, dailyQuota);
                notifyExternalQuotaWarning(used, dailyQuota);
            }
        } catch (RuntimeException ex) {
            log.warn("配额预警标记失败 userId={} error={}", userId, ex.getMessage());
        }
    }

    /** P-4：配额预警同时投递到外部告警通道，失败不影响站内通知。 */
    private void notifyExternalQuotaWarning(long used, int dailyQuota) {
        try {
            alertSettingService.notifyExternal(
                    "用户配额使用率达到 80%：" + used + "/" + dailyQuota + " tokens", "warning");
        } catch (RuntimeException ex) {
            log.warn("配额预警外部通道投递失败 error={}", ex.getMessage());
        }
    }

    /**
     * 当日已用 token 数，读取失败按 0 处理，供额度面板展示。
     */
    public long usedTokens(String userId) {
        try {
            Map<Object, Object> usage = redisTemplate.opsForHash().entries(key(userId));
            return parse(usage.get(FIELD_INPUT)) + parse(usage.get(FIELD_OUTPUT));
        } catch (RuntimeException ex) {
            log.warn("配额读取失败 userId={} error={}", userId, ex.getMessage());
            return 0L;
        }
    }

    /**
     * 当日请求次数，读取失败按 0 处理。
     */
    public long requestCount(String userId) {
        try {
            Map<Object, Object> usage = redisTemplate.opsForHash().entries(key(userId));
            return parse(usage.get(FIELD_REQUESTS));
        } catch (RuntimeException ex) {
            return 0L;
        }
    }

    public void record(String userId, int inputTokens, int outputTokens) {
        String key = key(userId);
        LocalDate today = LocalDate.now(EAST8);
        try {
            redisTemplate.opsForHash().increment(key, FIELD_INPUT, inputTokens);
            redisTemplate.opsForHash().increment(key, FIELD_OUTPUT, outputTokens);
            redisTemplate.opsForHash().increment(key, FIELD_REQUESTS, 1);
            redisTemplate.expire(key, TTL);

            String todayKey = TODAY_KEY_PREFIX + userId;
            redisTemplate.opsForHash().put(todayKey, "v", "1");
            redisTemplate.opsForHash().put(todayKey, "date", today.toString());
            redisTemplate.opsForHash().increment(todayKey, FIELD_INPUT, inputTokens);
            redisTemplate.opsForHash().increment(todayKey, FIELD_OUTPUT, outputTokens);
            redisTemplate.opsForHash().increment(todayKey, FIELD_REQUESTS, 1);
            redisTemplate.expire(todayKey, TODAY_TTL);
        } catch (RuntimeException ex) {
            log.warn("配额写入失败 userId={} error={}", userId, ex.getMessage());
        }
    }

    private long parse(Object value) {
        if (value == null) {
            return 0;
        }
        try {
            return Long.parseLong(value.toString());
        } catch (NumberFormatException ex) {
            return 0;
        }
    }

    private String key(String userId) {
        return KEY_PREFIX + userId + ":" + LocalDate.now(EAST8).format(DAY);
    }
}
