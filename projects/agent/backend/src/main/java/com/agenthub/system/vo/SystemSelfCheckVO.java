package com.agenthub.system.vo;

/**
 * 管理端系统自检结果，聚合数据库、缓存、智能面与 JVM 运行指标。
 *
 * <p>{@code status} 为 {@code up}（全部组件正常）或 {@code degraded}（存在异常组件）。</p>
 */
public record SystemSelfCheckVO(
        String status,
        String version,
        long checkedAt,
        long uptimeSeconds,
        ComponentCheck database,
        ComponentCheck redis,
        ComponentCheck python,
        JvmMetrics jvm) {

    /** 单个依赖组件的探测结果。 */
    public record ComponentCheck(String name, boolean ok, long latencyMs, String message) {
    }

    /** JVM 关键指标，便于管理员判断内存与线程压力。 */
    public record JvmMetrics(long heapUsedMb,
                             long heapMaxMb,
                             int processors,
                             int threadCount,
                             String javaVersion) {
    }
}
