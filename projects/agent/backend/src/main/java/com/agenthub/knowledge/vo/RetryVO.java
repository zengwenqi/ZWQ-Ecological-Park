package com.agenthub.knowledge.vo;

/**
 * 重试入库结果，见 05 §12.3。
 */
public record RetryVO(String docId, String taskId, String status) {
}
