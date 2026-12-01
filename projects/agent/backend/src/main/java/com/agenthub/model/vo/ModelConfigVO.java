package com.agenthub.model.vo;

/**
 * 模型配置视图，API Key 仅返回掩码。
 *
 * @param official  是否官方配置；官方配置所有用户可用，个人配置仅属主可用
 * @param builtin   是否由服务端配置文件内置；内置项网页端只读
 * @param ownerId   所属用户 ID；官方配置为 null
 * @param ownerName 所属用户展示名；官方配置为 null
 */
public record ModelConfigVO(
        String id,
        String name,
        String baseUrl,
        String modelName,
        boolean enabled,
        boolean official,
        boolean builtin,
        String ownerId,
        String ownerName,
        String apiKeyMasked,
        Long updatedAt) {
}
