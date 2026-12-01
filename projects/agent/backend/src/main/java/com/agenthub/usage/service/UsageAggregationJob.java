package com.agenthub.usage.service;

import com.agenthub.common.lock.DistributedLock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.LocalDate;
import java.time.ZoneOffset;

/**
 * 用量汇总定时任务，频率与契约 05 §6.1、§6.4 对齐。
 *
 * <p>每小时刷新当天与前一天，保证看板「小时级最终一致」；每日 01:10 兜底重算前一天。
 * 多实例部署时以 Redis 互斥保证同一时刻只有一个节点执行。</p>
 */
@Component
public class UsageAggregationJob {

    private static final Logger log = LoggerFactory.getLogger(UsageAggregationJob.class);
    private static final ZoneOffset EAST8 = ZoneOffset.ofHours(8);
    private static final Duration LOCK_TTL = Duration.ofMinutes(10);

    private final UsageDailyService usageDailyService;
    private final DistributedLock distributedLock;

    public UsageAggregationJob(UsageDailyService usageDailyService, DistributedLock distributedLock) {
        this.usageDailyService = usageDailyService;
        this.distributedLock = distributedLock;
    }

    /** 每小时 05 分：重算当天与前一天 */
    @Scheduled(cron = "0 5 * * * *")
    public void refreshRecent() {
        distributedLock.tryRun("job:usage:recent", LOCK_TTL, () -> {
            LocalDate today = LocalDate.now(EAST8);
            try {
                usageDailyService.refreshDay(today.minusDays(1));
                usageDailyService.refreshDay(today);
            } catch (RuntimeException ex) {
                log.error("用量小时汇总失败", ex);
            }
        });
    }

    /** 每日 01:10：兜底重算前一天，跨天后补齐完整数据 */
    @Scheduled(cron = "0 10 1 * * *")
    public void refreshYesterday() {
        distributedLock.tryRun("job:usage:yesterday", LOCK_TTL, () -> {
            try {
                usageDailyService.refreshDay(LocalDate.now(EAST8).minusDays(1));
            } catch (RuntimeException ex) {
                log.error("用量日汇总失败", ex);
            }
        });
    }
}
