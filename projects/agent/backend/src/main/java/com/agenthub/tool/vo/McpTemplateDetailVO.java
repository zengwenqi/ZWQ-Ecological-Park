package com.agenthub.tool.vo;

import com.agenthub.tool.entity.TemplateParam;

import java.util.List;

/**
 * 市场模板详情，包含安装配置与版本历史。
 */
public record McpTemplateDetailVO(
        String id,
        String name,
        String slug,
        String summary,
        String description,
        String category,
        String transport,
        String command,
        List<String> args,
        String url,
        List<TemplateParam> params,
        int timeoutMs,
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
        long updatedAt,
        List<McpTemplateVersionVO> versions) {
}
