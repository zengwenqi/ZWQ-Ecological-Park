package com.agenthub.prompt.dto;

import java.util.Map;

/**
 * 新建 Prompt 版本，契约见 05 §12.9 {@code POST /admin/prompts/{key}/versions}。
 */
public record CreatePromptVersionRequest(
        String content,
        Map<String, Object> variables,
        String changeNote) {
}
