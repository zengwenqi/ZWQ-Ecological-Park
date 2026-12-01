package com.agenthub.conversation.vo;

import java.util.List;

/**
 * 分享来源访问趋势，契约见 05 §12.28。
 *
 * <p>按来源域名聚合最近 N 天（1-30）的访问量，缺失日期补 0；
 * 与 {@link ShareStatsVO#sources()} 使用相同的域名归一规则。</p>
 */
public record ShareSourceTrendVO(
        String shareId,
        int days,
        List<SourceSeries> sources) {

    /** 单个来源的连续自然日访问序列。 */
    public record SourceSeries(String source, long total, List<DailyViews> days) {
    }

    /** 单日访问量。 */
    public record DailyViews(String date, long views) {
    }
}
