package com.agenthub.model.dto;

/**
 * 变更模型配置归属：{@code ownerId} 为空表示转为官方配置。
 */
public record TransferModelOwnerRequest(String ownerId) {
}
