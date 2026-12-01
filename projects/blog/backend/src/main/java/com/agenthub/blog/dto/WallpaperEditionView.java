package com.agenthub.blog.dto;

import java.time.LocalDateTime;
import java.util.Map;

/**
 * 背景期数概览：一个期数（栏目）里各场景的背景分布，便于后台一键应用/回滚。
 *
 * @param name        期数名称，如「第一期」
 * @param total       该期背景总数
 * @param activeCount 该期中正处于生效状态的背景数
 * @param scenes      场景 -> 该场景在此期的背景数量
 * @param coverUrl    该期最近一套背景的预览图（用于卡片封面）
 * @param createdAt   该期最早一套背景的上传时间
 */
public record WallpaperEditionView(
        String name,
        int total,
        int activeCount,
        Map<String, Integer> scenes,
        String coverUrl,
        LocalDateTime createdAt) {
}
