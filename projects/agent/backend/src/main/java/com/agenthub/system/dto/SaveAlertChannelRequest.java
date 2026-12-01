package com.agenthub.system.dto;

/**
 * 创建或更新系统告警通道，契约见 05 §12.27。
 *
 * @param name       通道名称，必填，≤64 个字符
 * @param webhookUrl Webhook 地址，必填，需以 http:// 或 https:// 开头，≤500 个字符
 * @param minLevel   最低接收级别：info / warning / error，缺省 warning
 * @param keyword    关键字过滤，逗号分隔，匹配告警原因，空表示不过滤，≤200 个字符
 * @param quietStart 通道级静默开始 HH:mm（东八区），与 quietEnd 成对出现
 * @param quietEnd   通道级静默结束 HH:mm（东八区），支持跨天
 * @param enabled    是否启用，缺省 true
 */
public record SaveAlertChannelRequest(
        String name,
        String webhookUrl,
        String minLevel,
        String keyword,
        String quietStart,
        String quietEnd,
        Boolean enabled) {
}
