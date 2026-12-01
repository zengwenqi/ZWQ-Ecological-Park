package com.agenthub.blog.dto;

/**
 * 管理端数值维护：文章阅读/点赞、曲目播放/点赞、食记阅读/点赞。
 * 传 null 表示该项保持不变。
 */
public record MetricsRequest(
        Long viewCount,
        Long likeCount,
        Long playCount) {
}
