package com.agenthub.prompt.vo;

import java.util.List;
import java.util.Map;

/**
 * Prompt 版本详情，契约见 05 §12.9 {@code GET /admin/prompts/{key}}。
 */
public record PromptDetailVO(String key, List<PromptVersionVO> versions) {

    public record PromptVersionVO(
            String id,
            int version,
            String status,
            String hash,
            String changeNote,
            String createdBy,
            long createdAt,
            String content,
            Map<String, Object> variables) {
    }
}
