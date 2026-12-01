package com.agenthub.prompt.dto;

/**
 * 回滚到指定 Prompt 版本，契约见 05 §12.9 {@code POST /admin/prompts/{key}/rollback}。
 */
public record RollbackPromptRequest(Integer version) {
}
