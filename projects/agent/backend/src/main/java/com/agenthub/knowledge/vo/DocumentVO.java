package com.agenthub.knowledge.vo;

/**
 * 文档视图，字段见 05 §12.0 {@code DocumentVO}；{@code chunkCount} 仅详情返回，列表为 0。
 */
public record DocumentVO(
        String id,
        String kbId,
        String name,
        String ext,
        String mime,
        long sizeBytes,
        String status,
        String errorCode,
        String errorMessage,
        int pageCount,
        int chunkCount,
        boolean ocr,
        int progress,
        boolean ocrTruncated,
        int ocrProcessedPages,
        long createdAt,
        Long parsedAt) {
}
