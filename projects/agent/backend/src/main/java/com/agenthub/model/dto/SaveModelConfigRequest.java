package com.agenthub.model.dto;

/**
 * 创建或更新自定义大模型配置。
 *
 * @param name      展示名称，必填，≤64 个字符，全局唯一
 * @param baseUrl   OpenAI 兼容接口地址，必填，需以 http:// 或 https:// 开头，≤512 个字符
 * @param apiKey    API Key，创建必填；更新时为空表示保留原密钥
 * @param modelName 模型名，必填，≤128 个字符
 * @param enabled   是否启用，缺省 true
 */
public record SaveModelConfigRequest(
        String name,
        String baseUrl,
        String apiKey,
        String modelName,
        Boolean enabled) {
}
