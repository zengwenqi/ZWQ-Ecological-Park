package com.agenthub.conversation.vo;

import java.util.List;

/**
 * 会话视图，字段见 05 §12.0；{@code summary} 仅在详情接口返回。
 *
 * <p>{@code tags} 为会话标签，{@code archived} 为归档标记；
 * {@code workspaceNodeId}/{@code workspaceNodePath} 为绑定的工作空间目录。</p>
 */
public record ConversationVO(
        String id,
        String title,
        boolean pinned,
        List<String> tags,
        boolean archived,
        int messageCount,
        Long lastMessageAt,
        String defaultMode,
        String defaultModelId,
        String workspaceNodeId,
        String workspaceNodePath,
        List<String> kbIds,
        String summary,
        Long createdAt,
        Long updatedAt) {
}
