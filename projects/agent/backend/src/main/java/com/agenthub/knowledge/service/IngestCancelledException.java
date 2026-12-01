package com.agenthub.knowledge.service;

/**
 * 入库任务在解析/切片过程中被取消（文档被删除或任务被置为取消）时抛出。
 *
 * <p>用于让耗时的 OCR 流、切片写入立即中止；捕获方不应把任务改写为失败。</p>
 */
public class IngestCancelledException extends RuntimeException {

    public IngestCancelledException(String taskId) {
        super("入库任务已取消 taskId=" + taskId);
    }
}
