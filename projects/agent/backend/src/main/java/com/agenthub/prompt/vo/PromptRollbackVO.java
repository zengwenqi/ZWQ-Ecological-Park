package com.agenthub.prompt.vo;

/**
 * 回滚 Prompt 响应，契约见 05 §12.9。
 */
public record PromptRollbackVO(String key, int activeVersion) {
}
