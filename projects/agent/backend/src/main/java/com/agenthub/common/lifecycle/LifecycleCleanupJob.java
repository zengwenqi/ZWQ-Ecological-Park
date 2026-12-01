package com.agenthub.common.lifecycle;

import com.agenthub.common.lock.DistributedLock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Duration;

/**
 * 生命周期清理定时任务，频率与契约 05 §6.3、§6.4 对齐。
 *
 * <p>多实例部署时以 Redis 互斥保证同一时刻只有一个节点执行。</p>
 */
@Component
public class LifecycleCleanupJob {

    private static final Logger log = LoggerFactory.getLogger(LifecycleCleanupJob.class);
    /** 5 分钟一次的清理与小时/每日任务分别使用覆盖调度间隔的租约 */
    private static final Duration SHORT_TTL = Duration.ofMinutes(15);
    private static final Duration LONG_TTL = Duration.ofHours(26);

    private final LifecycleCleanupService cleanupService;
    private final DistributedLock distributedLock;

    public LifecycleCleanupJob(LifecycleCleanupService cleanupService, DistributedLock distributedLock) {
        this.cleanupService = cleanupService;
        this.distributedLock = distributedLock;
    }

    /** 僵死入库任务：每 5 分钟 */
    @Scheduled(initialDelayString = "PT1M", fixedDelayString = "PT5M")
    public void resetStaleIngestTasks() {
        distributedLock.tryRun("job:lifecycle:stale-ingest", SHORT_TTL, () -> {
            try {
                cleanupService.resetStaleIngestTasks();
            } catch (RuntimeException ex) {
                log.error("僵死入库任务重置失败", ex);
            }
        });
    }

    /** 临时知识库：每小时 */
    @Scheduled(initialDelayString = "PT3M", fixedDelayString = "PT1H")
    public void cleanupTempKnowledgeBases() {
        distributedLock.tryRun("job:lifecycle:temp-kb", LONG_TTL, () -> {
            try {
                cleanupService.cleanupTempKnowledgeBases();
            } catch (RuntimeException ex) {
                log.error("临时知识库清理失败", ex);
            }
        });
    }

    /** 过期数据物理删除：每日 02:30 */
    @Scheduled(cron = "0 30 2 * * *")
    public void purgeExpired() {
        distributedLock.tryRun("job:lifecycle:purge-expired", LONG_TTL, () -> {
            try {
                cleanupService.purgeExpired();
            } catch (RuntimeException ex) {
                log.error("过期数据物理删除失败", ex);
            }
        });
    }

    /** 保留策略清理：每日 02:40，契约 05 §6.6 */
    @Scheduled(cron = "0 40 2 * * *")
    public void purgeRetention() {
        distributedLock.tryRun("job:lifecycle:purge-retention", LONG_TTL, () -> {
            try {
                cleanupService.purgeRetention();
            } catch (RuntimeException ex) {
                log.error("保留策略清理失败", ex);
            }
        });
    }
}
