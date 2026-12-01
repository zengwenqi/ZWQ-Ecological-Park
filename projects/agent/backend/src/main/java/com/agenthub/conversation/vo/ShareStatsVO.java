package com.agenthub.conversation.vo;

import java.util.List;

/**
 * 分享访问统计，契约见 05 §12.24。
 *
 * <p>{@code days} 为连续自然日序列，无访问的日期补 0，便于前端直接画趋势；
 * {@code sources} 为按来源域名聚合的 Top 5，{@code ratio} 为占全量访问的比例（0-1）。</p>
 */
public record ShareStatsVO(
        String shareId,
        long totalViews,
        long uniqueVisitors,
        long todayViews,
        Long lastViewedAt,
        List<DailyStat> days,
        List<SourceStat> sources) {

    /** 单日访问量与独立访客数。 */
    public record DailyStat(String date, long views, long visitors) {
    }

    /** 来源域名及占比，无 Referer 归为「直接访问」。 */
    public record SourceStat(String source, long views, double ratio) {
    }
}
