package com.agenthub.knowledge.agent;

/**
 * 扫描件 PDF 文本提取客户端：Java 侧抽取文本层过少时回退调用智能面 OCR。
 */
public interface OcrClient {

    /**
     * @param content  PDF 原始字节
     * @param filename 文件名，仅用于日志与智能面校验
     * @param dpi      渲染分辨率，为空时使用智能面默认配置
     * @param maxPages 最大 OCR 页数，为空时使用智能面默认配置
     * @param progress 页级进度回调，可为空
     */
    OcrResult extractPdf(byte[] content, String filename, Integer dpi, Integer maxPages,
                         PageProgress progress);

    /**
     * 每处理完一页回调一次。
     *
     * @param processed 已处理页数
     * @param limit     本次计划处理页数（受智能面 max_pages 限制）
     * @param total     PDF 总页数
     */
    @FunctionalInterface
    interface PageProgress {
        void onPage(int processed, int limit, int total);
    }

    record OcrResult(int pageCount, int processedPages, int ocrPages, int textChars,
                     boolean truncated, String text) {
    }
}
