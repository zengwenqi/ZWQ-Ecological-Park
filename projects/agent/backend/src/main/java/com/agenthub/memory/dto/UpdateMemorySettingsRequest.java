package com.agenthub.memory.dto;

import jakarta.validation.constraints.NotNull;

/**
 * 更新长期记忆开关，契约见 05 §12.5 M-05。
 */
public record UpdateMemorySettingsRequest(@NotNull Boolean enabled) {
}
