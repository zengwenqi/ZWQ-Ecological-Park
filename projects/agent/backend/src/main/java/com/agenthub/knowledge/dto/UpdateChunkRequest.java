package com.agenthub.knowledge.dto;

import jakarta.validation.constraints.NotNull;

/**
 * 启用/禁用切片，见 05 §12.3 {@code PATCH /chunks/{chunkId}}。
 */
public record UpdateChunkRequest(@NotNull(message = "enabled 不能为空") Boolean enabled) {
}
