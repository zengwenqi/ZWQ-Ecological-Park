package com.agenthub.tool.vo;

/**
 * 市场模板列表项，附带当前用户的安装与评分状态。
 */
public record McpTemplateVO(
        String id,
        String name,
        String slug,
        String summary,
        String description,
        String category,
        String transport,
        String version,
        int installCount,
        double ratingAvg,
        int ratingCount,
        Integer myScore,
        boolean installed,
        String installedServerId,
        String installedVersion,
        boolean upgradeAvailable,
        boolean enabled,
        String reviewStatus,
        String reviewComment,
        Long reviewedAt,
        String createdBy,
        long createdAt,
        long updatedAt) {
}
