package com.agenthub.dashboard.vo;

import java.util.List;

/**
 * 工具调用统计，契约见 05 §12.8 {@code GET /dashboard/tools}。
 *
 * <p>{@code failures} 为失败原因分布，reason 已中文化。</p>
 */
public record ToolUsageVO(List<ToolUsageItemVO> items, List<ToolFailureVO> failures) {

    public record ToolUsageItemVO(
            String toolName,
            long calls,
            double successRate,
            long p95DurationMs) {
    }

    public record ToolFailureVO(String reason, long count) {
    }
}
