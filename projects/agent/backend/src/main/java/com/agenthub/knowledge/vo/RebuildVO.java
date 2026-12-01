package com.agenthub.knowledge.vo;

/**
 * 重建索引结果，见 05 §12.3。
 */
public record RebuildVO(int indexVersion, String status, int taskCount) {
}
