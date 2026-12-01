package com.agenthub.dashboard.vo;

import java.util.List;

/**
 * 成本趋势，契约见 05 §12.8 {@code GET /dashboard/cost}。
 *
 * <p>{@code users} 为区间内成本最高的用户，普通用户仅返回本人。</p>
 */
public record CostTrendVO(List<CostItemVO> items, double total, List<CostUserVO> users) {

    public record CostItemVO(
            String date,
            String model,
            long inputTokens,
            long outputTokens,
            double cost) {
    }

    public record CostUserVO(
            String userId,
            String name,
            long tokens,
            double cost) {
    }
}
