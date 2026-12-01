package com.agenthub.prompt.vo;

import java.util.List;

/**
 * Prompt 键列表，契约见 05 §12.9 {@code GET /admin/prompts}。
 */
public record PromptListVO(List<PromptSummaryVO> items) {

    public record PromptSummaryVO(
            String key,
            String name,
            String description,
            Integer activeVersion,
            long updatedAt) {
    }
}
