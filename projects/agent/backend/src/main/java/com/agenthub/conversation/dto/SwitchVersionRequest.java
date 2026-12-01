package com.agenthub.conversation.dto;

import jakarta.validation.constraints.NotBlank;

/**
 * 切换版本请求，契约见 05 §12.2。
 */
public record SwitchVersionRequest(
        @NotBlank(message = "versionId 不能为空")
        String versionId) {
}
