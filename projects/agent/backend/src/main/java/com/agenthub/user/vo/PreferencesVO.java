package com.agenthub.user.vo;

import java.util.List;

/**
 * 用户偏好视图，契约 §12.1 偏好接口。
 */
public record PreferencesVO(
        boolean memoryEnabled,
        String theme,
        String defaultMode,
        List<String> defaultKbIds) {
}
