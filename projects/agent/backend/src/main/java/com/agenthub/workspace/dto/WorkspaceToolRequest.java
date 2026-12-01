package com.agenthub.workspace.dto;

/**
 * 智能面调用工作空间内部工具时的请求体。
 */
public record WorkspaceToolRequest(String userId,
                                   String conversationId,
                                   String folderId,
                                   String path,
                                   String content) {
}
