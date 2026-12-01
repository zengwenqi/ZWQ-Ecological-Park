package com.agenthub.usage.vo;

/**
 * 当日额度快照，供对话页展示与禁用输入。
 *
 * @param date      统计日（东八区 yyyy-MM-dd）
 * @param dailyQuota 每日额度上限，0 表示不限制
 * @param used      已用 token
 * @param remaining 剩余 token
 * @param ratio     已用比例（0-1）
 * @param exhausted 是否已用尽
 * @param requests  当日请求次数
 */
public record QuotaVO(
        String date,
        int dailyQuota,
        long used,
        long remaining,
        double ratio,
        boolean exhausted,
        long requests) {
}
