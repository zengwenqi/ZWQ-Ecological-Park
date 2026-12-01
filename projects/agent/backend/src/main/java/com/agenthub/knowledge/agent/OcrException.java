package com.agenthub.knowledge.agent;

/**
 * 扫描件 OCR 调用失败。
 */
public class OcrException extends RuntimeException {

    public OcrException(String message) {
        super(message);
    }

    public OcrException(String message, Throwable cause) {
        super(message, cause);
    }
}
