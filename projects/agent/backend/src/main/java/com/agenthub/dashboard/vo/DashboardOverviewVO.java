package com.agenthub.dashboard.vo;

/**
 * 看板总览，契约见 05 §12.8 {@code GET /dashboard/overview}。
 */
public record DashboardOverviewVO(
        long requests,
        double successRate,
        long avgFirstTokenMs,
        long p95FirstTokenMs,
        long totalTokens,
        double cost,
        int activeUsers,
        long toolCalls,
        double quotaUsedRatio) {
}
