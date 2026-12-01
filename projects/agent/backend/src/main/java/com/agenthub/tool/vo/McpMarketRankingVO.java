package com.agenthub.tool.vo;

import java.util.List;

/**
 * 市场排行：按工具调用次数与安装次数排序。
 */
public record McpMarketRankingVO(List<Item> items) {

    public record Item(
            String templateId,
            String name,
            String slug,
            String category,
            long callCount,
            int installCount,
            double ratingAvg,
            int ratingCount) {
    }
}
