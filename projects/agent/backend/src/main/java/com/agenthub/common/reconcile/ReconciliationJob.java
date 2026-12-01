package com.agenthub.common.reconcile;

import com.agenthub.common.lock.DistributedLock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Duration;

/**
 * 一致性对账定时任务，时刻与契约 05 §6.4 对齐。
 *
 * <p>多实例部署时以 Redis 互斥保证同一时刻只有一个节点执行。</p>
 */
@Component
public class ReconciliationJob {

    private static final Logger log = LoggerFactory.getLogger(ReconciliationJob.class);
    private static final Duration LOCK_TTL = Duration.ofHours(1);

    private final ReconciliationService reconciliationService;
    private final DistributedLock distributedLock;

    public ReconciliationJob(ReconciliationService reconciliationService, DistributedLock distributedLock) {
        this.reconciliationService = reconciliationService;
        this.distributedLock = distributedLock;
    }

    /** 孤立引用：每日 04:00 */
    @Scheduled(cron = "0 0 4 * * *")
    public void reconcileOrphanCitations() {
        distributedLock.tryRun("job:reconcile:orphan-citations", LOCK_TTL, () -> {
            try {
                reconciliationService.reconcileOrphanCitations();
            } catch (RuntimeException ex) {
                log.error("孤立引用对账失败", ex);
            }
        });
    }

    /** 计数校准：每日 04:20 */
    @Scheduled(cron = "0 20 4 * * *")
    public void recalibrateCounts() {
        distributedLock.tryRun("job:reconcile:counts", LOCK_TTL, () -> {
            try {
                reconciliationService.recalibrateKnowledgeBaseCounts();
            } catch (RuntimeException ex) {
                log.error("计数校准失败", ex);
            }
        });
    }

    /** 用量对账：每日 05:00 */
    @Scheduled(cron = "0 0 5 * * *")
    public void reconcileUsage() {
        distributedLock.tryRun("job:reconcile:usage", LOCK_TTL, () -> {
            try {
                reconciliationService.reconcileUsage();
            } catch (RuntimeException ex) {
                log.error("用量对账失败", ex);
            }
        });
    }
}
