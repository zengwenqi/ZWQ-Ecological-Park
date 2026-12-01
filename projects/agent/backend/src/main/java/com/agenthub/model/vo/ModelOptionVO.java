package com.agenthub.model.vo;

/**
 * 对话可选模型，不包含 baseUrl 与 API Key。
 *
 * @param official 是否官方配置，前端据此区分「官方 / 个人」
 */
public record ModelOptionVO(
        String id,
        String name,
        String modelName,
        boolean official) {
}
