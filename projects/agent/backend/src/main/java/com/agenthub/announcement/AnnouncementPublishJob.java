package com.agenthub.announcement;

import com.agenthub.common.lock.DistributedLock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Duration;

/**
 * 定时公告发布任务：每分钟扫描到点的 scheduled 公告并广播。
 *
 * <p>多实例部署时以 Redis 互斥避免重复发布。</p>
 */
@Component
public class AnnouncementPublishJob {

    private static final Logger log = LoggerFactory.getLogger(AnnouncementPublishJob.class);
    /** 调度间隔 1 分钟，租约需要覆盖到下一次执行 */
    private static final Duration LOCK_TTL = Duration.ofMinutes(5);

    private final AnnouncementService announcementService;
    private final DistributedLock distributedLock;

    public AnnouncementPublishJob(AnnouncementService announcementService, DistributedLock distributedLock) {
        this.announcementService = announcementService;
        this.distributedLock = distributedLock;
    }

    @Scheduled(initialDelayString = "PT30S", fixedDelayString = "PT1M")
    public void publishDueAnnouncements() {
        distributedLock.tryRun("job:announcement:publish", LOCK_TTL, () -> {
            try {
                int published = announcementService.publishDue();
                if (published > 0) {
                    log.info("定时公告已发布 {} 条", published);
                }
            } catch (RuntimeException ex) {
                log.error("定时公告发布任务失败", ex);
            }
        });
    }
}
