package com.agenthub.attachment.service;

import com.agenthub.common.lock.DistributedLock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Duration;

/**
 * 临时附件过期清理，每小时执行一次。
 *
 * <p>多实例部署时以 Redis 互斥保证同一时刻只有一个节点执行。</p>
 */
@Component
public class AttachmentCleanupJob {

    private static final Logger log = LoggerFactory.getLogger(AttachmentCleanupJob.class);
    /** 调度间隔 1 小时，租约需要覆盖到下一次执行 */
    private static final Duration LOCK_TTL = Duration.ofHours(2);

    private final AttachmentService attachmentService;
    private final DistributedLock distributedLock;

    public AttachmentCleanupJob(AttachmentService attachmentService, DistributedLock distributedLock) {
        this.attachmentService = attachmentService;
        this.distributedLock = distributedLock;
    }

    @Scheduled(initialDelayString = "PT5M", fixedDelayString = "PT1H")
    public void cleanup() {
        distributedLock.tryRun("job:attachment:cleanup", LOCK_TTL, () -> {
            try {
                attachmentService.cleanupExpired();
            } catch (RuntimeException ex) {
                log.error("临时附件清理任务失败", ex);
            }
        });
    }
}
