package com.agenthub.portal.media;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * 回收站定时清理：每小时检查一次，彻底删除进入回收站超过 24 小时的素材。
 */
@Component
public class MediaTrashScheduler {

    private static final Logger log = LoggerFactory.getLogger(MediaTrashScheduler.class);

    private final PortalMediaService mediaService;

    public MediaTrashScheduler(PortalMediaService mediaService) {
        this.mediaService = mediaService;
    }

    @Scheduled(initialDelayString = "PT2M", fixedDelayString = "PT1H")
    public void purgeExpiredTrash() {
        try {
            mediaService.purgeExpiredTrash();
        } catch (Exception ex) {
            log.warn("回收站定时清理失败", ex);
        }
    }
}
