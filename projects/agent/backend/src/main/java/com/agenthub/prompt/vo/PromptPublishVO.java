package com.agenthub.prompt.vo;

/**
 * 发布 Prompt 版本响应，契约见 05 §12.9。
 */
public record PromptPublishVO(String key, int activeVersion, String hash) {
}
