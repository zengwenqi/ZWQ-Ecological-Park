package com.agenthub.usage.service;

import com.agenthub.common.util.Ulid;
import com.agenthub.usage.entity.UsageDaily;
import com.agenthub.usage.mapper.UsageDailyMapper;
import com.agenthub.usage.mapper.UsageRows;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 用量日汇总，契约见 05 §4.8、§6.1、§6.4、§7.1。
 *
 * <p>汇总以 {@code message_version} 明细为准按东八区自然日重算；Redis 仅作实时展示
 * 与配额计数的缓存，任何 Redis 异常都只记录日志，不影响数据库结果。</p>
 */
@Service
public class UsageDailyService {

    private static final Logger log = LoggerFactory.getLogger(UsageDailyService.class);

    /** 与看板保持一致的折算单价（元 / token） */
    static final double COST_PER_INPUT_TOKEN = 0.000002D;
    static final double COST_PER_OUTPUT_TOKEN = 0.000008D;

    private static final ZoneOffset EAST8 = ZoneOffset.ofHours(8);
    private static final DateTimeFormatter DAY = DateTimeFormatter.BASIC_ISO_DATE;
    private static final String USAGE_KEY_PREFIX = "agenthub:usage:today:";
    private static final String QUOTA_KEY_PREFIX = "agenthub:quota:daily:";
    private static final Duration USAGE_TTL = Duration.ofHours(48);
    private static final Duration QUOTA_TTL = Duration.ofHours(25);
    /** 看板回源补偿的最大天数，避免一次请求重算过长区间 */
    private static final int ENSURE_MAX_DAYS = 31;

    private final UsageDailyMapper mapper;
    private final StringRedisTemplate redisTemplate;

    public UsageDailyService(UsageDailyMapper mapper, StringRedisTemplate redisTemplate) {
        this.mapper = mapper;
        this.redisTemplate = redisTemplate;
    }

    /**
     * 重算某一天的汇总，先删后插保证幂等；完成后同步当日 Redis 实时用量。
     */
    @Transactional
    public int refreshDay(LocalDate statDate) {
        LocalDateTime start = statDate.atStartOfDay().minusHours(8);
        List<UsageRows.Aggregate> rows = mapper.aggregate(start, start.plusDays(1));
        mapper.deleteByDate(statDate);

        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        List<UsageDaily> saved = new ArrayList<>(rows.size());
        for (UsageRows.Aggregate row : rows) {
            long input = value(row.getInputTokens());
            long output = value(row.getOutputTokens());
            UsageDaily item = new UsageDaily();
            item.setId(Ulid.generate());
            item.setUserId(row.getUserId());
            item.setStatDate(statDate);
            item.setRoute(row.getRoute() == null ? "" : row.getRoute());
            item.setModel(row.getModel() == null ? "" : row.getModel());
            item.setRequestCount(intValue(row.getRequestCount()));
            item.setSuccessCount(intValue(row.getSuccessCount()));
            item.setInputTokens(input);
            item.setOutputTokens(output);
            item.setCostAmount(cost(input, output));
            item.setCreatedAt(now);
            item.setUpdatedAt(now);
            mapper.insert(item);
            saved.add(item);
        }
        if (statDate.equals(today())) {
            syncRealtimeRedis(saved, statDate);
        }
        log.info("用量汇总完成 date={} rows={}", statDate, saved.size());
        return saved.size();
    }

    /**
     * 区间汇总；若区间内某天尚未汇总则先回源补偿，最多回溯 {@value #ENSURE_MAX_DAYS} 天。
     */
    public UsageSummary summary(LocalDate from, LocalDate to, String userId) {
        ensureRange(from, to);
        UsageRows.Total total = mapper.total(from, to, userId);
        int activeUsers = mapper.distinctUsers(from, to, userId);
        return new UsageSummary(value(total.getRequestCount()), value(total.getSuccessCount()),
                value(total.getInputTokens()), value(total.getOutputTokens()),
                total.getCostAmount() == null ? BigDecimal.ZERO : total.getCostAmount(),
                activeUsers);
    }

    public List<CostItem> costItems(LocalDate from, LocalDate to, String userId, String model) {
        ensureRange(from, to);
        return mapper.costRows(from, to, userId, model).stream()
                .map(row -> new CostItem(row.getStatDate(),
                        row.getModel() == null ? "" : row.getModel(),
                        value(row.getInputTokens()), value(row.getOutputTokens()),
                        row.getCostAmount() == null ? 0D : row.getCostAmount().doubleValue()))
                .toList();
    }

    /**
     * 当日 token 用量：优先汇总表，缺失时回源明细，保证配额展示与校验口径一致。
     */
    public long todayTokens(String userId) {
        LocalDate today = today();
        if (mapper.countByDate(today) > 0) {
            UsageRows.Total total = mapper.total(today, today, userId);
            return value(total.getInputTokens()) + value(total.getOutputTokens());
        }
        LocalDateTime start = today.atStartOfDay().minusHours(8);
        Long tokens = mapper.detailTokens(start, start.plusDays(1), userId);
        return tokens == null ? 0L : tokens;
    }

    /**
     * 用量对账：以明细重算结果为准修正 Redis 日计数，并记录差异。
     *
     * @return 与 Redis 存在差异的用户数
     */
    public int reconcile(LocalDate statDate) {
        List<UsageDaily> previous = mapper.selectList(Wrappers.<UsageDaily>lambdaQuery()
                .eq(UsageDaily::getStatDate, statDate));
        Map<String, Long> before = readQuotaTokens(perUser(previous).keySet(), statDate);
        refreshDay(statDate);
        List<UsageDaily> rows = mapper.selectList(Wrappers.<UsageDaily>lambdaQuery()
                .eq(UsageDaily::getStatDate, statDate));
        Map<String, long[]> perUser = perUser(rows);
        int mismatched = 0;
        for (Map.Entry<String, long[]> entry : perUser.entrySet()) {
            Long cached = before.get(entry.getKey());
            long actual = entry.getValue()[1] + entry.getValue()[2];
            if (cached != null && cached != actual) {
                mismatched++;
                double ratio = actual == 0 ? 1D : Math.abs(cached - actual) / (double) actual;
                if (ratio > 0.01D) {
                    log.warn("用量对账差异 userId={} date={} redis={} detail={} ratio={}",
                            entry.getKey(), statDate, cached, actual, String.format("%.4f", ratio));
                }
            }
            writeRealtime(entry.getKey(), statDate, entry.getValue());
        }
        log.info("用量对账完成 date={} users={} mismatched={}", statDate, perUser.size(), mismatched);
        return mismatched;
    }

    private void ensureRange(LocalDate from, LocalDate to) {
        if (from == null || to == null || from.isAfter(to)) {
            return;
        }
        LocalDate earliest = to.minusDays(ENSURE_MAX_DAYS - 1L);
        LocalDate start = from.isBefore(earliest) ? earliest : from;
        for (LocalDate date = start; !date.isAfter(to); date = date.plusDays(1)) {
            if (mapper.countByDate(date) == 0) {
                refreshDay(date);
            }
        }
    }

    private void syncRealtimeRedis(List<UsageDaily> rows, LocalDate statDate) {
        perUser(rows).forEach((userId, values) -> {
            try {
                writeRealtime(userId, statDate, values);
            } catch (RuntimeException ex) {
                log.warn("实时用量写入失败 userId={} date={} error={}", userId, statDate, ex.getMessage());
            }
        });
    }

    private void writeRealtime(String userId, LocalDate statDate, long[] values) {
        String usageKey = USAGE_KEY_PREFIX + userId;
        Map<String, String> usage = new LinkedHashMap<>();
        usage.put("v", "1");
        usage.put("date", statDate.toString());
        usage.put("requests", String.valueOf(values[0]));
        usage.put("inputTokens", String.valueOf(values[1]));
        usage.put("outputTokens", String.valueOf(values[2]));
        redisTemplate.opsForHash().putAll(usageKey, usage);
        redisTemplate.expire(usageKey, USAGE_TTL);

        if (statDate.equals(today())) {
            String quotaKey = QUOTA_KEY_PREFIX + userId + ":" + statDate.format(DAY);
            Map<String, String> quota = new LinkedHashMap<>();
            quota.put("requests", String.valueOf(values[0]));
            quota.put("inputTokens", String.valueOf(values[1]));
            quota.put("outputTokens", String.valueOf(values[2]));
            redisTemplate.opsForHash().putAll(quotaKey, quota);
            redisTemplate.expire(quotaKey, QUOTA_TTL);
        }
    }

    private Map<String, Long> readQuotaTokens(java.util.Collection<String> userIds, LocalDate statDate) {
        Map<String, Long> result = new LinkedHashMap<>();
        if (userIds == null || userIds.isEmpty()) {
            return result;
        }
        try {
            for (String userId : userIds) {
                String key = QUOTA_KEY_PREFIX + userId + ":" + statDate.format(DAY);
                Map<Object, Object> entries = redisTemplate.opsForHash().entries(key);
                if (entries.isEmpty()) {
                    continue;
                }
                result.put(userId, parse(entries.get("inputTokens")) + parse(entries.get("outputTokens")));
            }
        } catch (RuntimeException ex) {
            log.warn("用量对账读取 Redis 失败 date={} error={}", statDate, ex.getMessage());
        }
        return result;
    }

    private Map<String, long[]> perUser(List<UsageDaily> rows) {
        Map<String, long[]> grouped = new LinkedHashMap<>();
        for (UsageDaily row : rows) {
            long[] values = grouped.computeIfAbsent(row.getUserId(), ignored -> new long[3]);
            values[0] += intValue(row.getRequestCount());
            values[1] += value(row.getInputTokens());
            values[2] += value(row.getOutputTokens());
        }
        return grouped;
    }

    private static LocalDate today() {
        return LocalDate.now(EAST8);
    }

    private static BigDecimal cost(long inputTokens, long outputTokens) {
        double amount = inputTokens * COST_PER_INPUT_TOKEN + outputTokens * COST_PER_OUTPUT_TOKEN;
        return BigDecimal.valueOf(amount).setScale(6, RoundingMode.HALF_UP);
    }

    private static long value(Long number) {
        return number == null ? 0L : number;
    }

    private static int intValue(Integer number) {
        return number == null ? 0 : number;
    }

    private static long parse(Object value) {
        if (value == null) {
            return 0L;
        }
        try {
            return Long.parseLong(value.toString());
        } catch (NumberFormatException ex) {
            return 0L;
        }
    }

    /**
     * 看板用量汇总。
     */
    public record UsageSummary(long requests, long success, long inputTokens, long outputTokens,
                               BigDecimal cost, int activeUsers) {

        public long totalTokens() {
            return inputTokens + outputTokens;
        }

        public double costValue() {
            return cost.doubleValue();
        }
    }

    public record CostItem(String date, String model, long inputTokens, long outputTokens, double cost) {
    }
}
