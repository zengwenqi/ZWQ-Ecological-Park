package com.agenthub.workspace.vo;

/**
 * 文本文件内容，供右侧看板与高亮预览使用；二进制或超限时 {@code content} 为空。
 */
public record WorkspaceFileTextVO(String id,
                                  String name,
                                  String path,
                                  String mimeType,
                                  String language,
                                  boolean binary,
                                  boolean truncated,
                                  long sizeBytes,
                                  String content) {
}
