package com.agenthub.user.dto;

import jakarta.validation.constraints.Size;

import java.util.List;

/**
 * 更新偏好请求，仅更新提供的字段；{@code defaultKbIds} 传空数组表示清空。
 */
public record UpdatePreferencesRequest(
        Boolean memoryEnabled,
        String theme,
        String defaultMode,
        @Size(max = 3, message = "默认知识库最多 3 个")
        List<@Size(max = 26, message = "知识库标识不合法") String> defaultKbIds) {
}
