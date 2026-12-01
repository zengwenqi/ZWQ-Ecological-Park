package com.agenthub.system.vo;

/**
 * 系统自检历史记录，供自检页展示趋势与告警。
 */
public record SystemCheckRecordVO(
        String id,
        String status,
        boolean databaseOk,
        long databaseLatencyMs,
        boolean redisOk,
        long redisLatencyMs,
        long heapUsedMb,
        long heapMaxMb,
        int threadCount,
        boolean alert,
        String alertReason,
        long checkedAt) {
}
