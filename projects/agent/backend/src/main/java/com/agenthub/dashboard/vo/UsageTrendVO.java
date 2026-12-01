package com.agenthub.dashboard.vo;

import java.util.List;

/**
 * 用量趋势，契约见 05 §12.8 {@code GET /dashboard/usage}。
 */
public record UsageTrendVO(List<UsageItemVO> items) {

    public record UsageItemVO(
            String date,
            String route,
            long requests,
            double successRate,
            long firstTokenP50,
            long firstTokenP95,
            long durationP95) {
    }
}
