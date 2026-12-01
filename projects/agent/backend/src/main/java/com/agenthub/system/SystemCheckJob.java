package com.agenthub.system;

import com.agenthub.common.lock.DistributedLock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Duration;

/**
 * 系统自检定时任务，契约见 05 §6.7。
 *
 * <p>每 5 分钟探测一次并记录历史，异常通过历史服务的阈值告警通知管理员；
 * 每日 03:20 清理 30 天前的记录。多实例部署时以 Redis 互斥避免重复记录。</p>
 */
@Component
public class SystemCheckJob {

    private static final Logger log = LoggerFactory.getLogger(SystemCheckJob.class);
    /** 调度间隔 5 分钟；清理任务每日执行，租约覆盖一天以上 */
    private static final Duration CHECK_TTL = Duration.ofMinutes(15);
    private static final Duration PURGE_TTL = Duration.ofHours(26);

    private final SystemSelfCheckService selfCheckService;
    private final SystemCheckHistoryService historyService;
    private final DistributedLock distributedLock;

    public SystemCheckJob(SystemSelfCheckService selfCheckService,
                          SystemCheckHistoryService historyService,
                          DistributedLock distributedLock) {
        this.selfCheckService = selfCheckService;
        this.historyService = historyService;
        this.distributedLock = distributedLock;
    }

    @Scheduled(initialDelayString = "PT2M", fixedDelayString = "PT5M")
    public void recordCheck() {
        distributedLock.tryRun("job:system:check", CHECK_TTL, () -> {
            try {
                historyService.checkAndRecord(selfCheckService);
            } catch (RuntimeException ex) {
                log.error("系统自检记录失败", ex);
            }
        });
    }

    @Scheduled(cron = "0 20 3 * * *")
    public void purgeHistory() {
        distributedLock.tryRun("job:system:check-purge", PURGE_TTL, () -> {
            try {
                int removed = historyService.purgeOlderThanDays(30);
                if (removed > 0) {
                    log.info("系统自检历史清理完成 removed={}", removed);
                }
            } catch (RuntimeException ex) {
                log.error("系统自检历史清理失败", ex);
            }
        });
    }
}
