package com.agenthub.knowledge.vo;

/**
 * 批量上传的单个文件结果，见 05 §12.3 {@code POST /knowledge-bases/{id}/documents}。
 */
public record UploadItemVO(
        String fileName,
        String docId,
        String status,
        boolean duplicate,
        String errorCode,
        String errorMessage) {
}
