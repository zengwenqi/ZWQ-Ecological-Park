package com.agenthub.tool.vo;

/**
 * 评分结果，返回最新均分与当前用户评分。
 */
public record McpRatingVO(
        String templateId,
        double ratingAvg,
        int ratingCount,
        int myScore) {
}
