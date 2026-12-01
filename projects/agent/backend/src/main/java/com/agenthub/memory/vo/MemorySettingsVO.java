package com.agenthub.memory.vo;

import java.util.Map;

/**
 * 记忆开关与统计，契约见 05 §12.5 M-04。
 *
 * @param activeCount     生效中条数
 * @param archivedCount   已归档条数
 * @param typeCounts      生效中记忆的类型分布（preference/fact/constraint）
 * @param lastExtractedAt 最近新增记忆时间
 * @param lastUsedAt      最近一次被注入使用的时间
 */
public record MemorySettingsVO(boolean enabled, long itemCount, long activeCount, long archivedCount,
                               Map<String, Long> typeCounts, Long lastExtractedAt, Long lastUsedAt) {
}
