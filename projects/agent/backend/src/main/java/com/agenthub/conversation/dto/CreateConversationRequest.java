package com.agenthub.conversation.dto;

import java.util.List;

/**
 * 新建会话请求，契约 §12.2。
 *
 * <p>{@code workspaceNodeId} 指定会话绑定的工作空间目录，空表示不绑定。</p>
 */
public record CreateConversationRequest(String title, String defaultMode, List<String> kbIds,
                                        String workspaceNodeId) {
}
