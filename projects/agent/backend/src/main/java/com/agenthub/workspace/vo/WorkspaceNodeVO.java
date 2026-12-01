package com.agenthub.workspace.vo;

import com.agenthub.workspace.entity.WorkspaceNode;

import java.time.LocalDateTime;

/**
 * 工作空间节点视图。
 */
public record WorkspaceNodeVO(String id,
                              String parentId,
                              String name,
                              String path,
                              String nodeType,
                              String mimeType,
                              long sizeBytes,
                              String source,
                              String conversationId,
                              LocalDateTime updatedAt) {

    public static WorkspaceNodeVO of(WorkspaceNode node) {
        return new WorkspaceNodeVO(
                node.getId(),
                node.getParentId(),
                node.getName(),
                node.getPath(),
                node.getNodeType(),
                node.getMimeType(),
                node.getSizeBytes() == null ? 0L : node.getSizeBytes(),
                node.getSource(),
                node.getConversationId(),
                node.getUpdatedAt());
    }
}
