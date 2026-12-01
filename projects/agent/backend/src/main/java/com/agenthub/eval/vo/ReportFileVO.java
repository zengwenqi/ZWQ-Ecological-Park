package com.agenthub.eval.vo;

/**
 * 报告文件流，由控制器写出附件下载。
 */
public record ReportFileVO(String filename, String contentType, byte[] content) {
}
