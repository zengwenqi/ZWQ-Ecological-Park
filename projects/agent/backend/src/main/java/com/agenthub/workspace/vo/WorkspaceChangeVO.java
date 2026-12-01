package com.agenthub.workspace.vo;

import com.agenthub.workspace.entity.WorkspaceChange;

import java.time.LocalDateTime;

/**
 * 变更摘要：列表接口只返回统计，打开详情时才生成结构化 diff。
 */
public record WorkspaceChangeVO(String id,
                                String conversationId,
                                String path,
                                String op,
                                String status,
                                int additions,
                                int deletions,
                                boolean revertible,
                                LocalDateTime createdAt) {

    public static WorkspaceChangeVO of(WorkspaceChange change) {
        return new WorkspaceChangeVO(
                change.getId(),
                change.getConversationId(),
                change.getTargetPath(),
                change.getOp(),
                change.getStatus(),
                change.getAdditions() == null ? 0 : change.getAdditions(),
                change.getDeletions() == null ? 0 : change.getDeletions(),
                !Boolean.FALSE.equals(change.getRevertible()),
                change.getCreatedAt());
    }
}
