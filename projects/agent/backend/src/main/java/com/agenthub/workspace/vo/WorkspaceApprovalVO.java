package com.agenthub.workspace.vo;

import com.agenthub.workspace.entity.WorkspaceApproval;

/**
 * 工作空间写操作审批视图。
 */
public record WorkspaceApprovalVO(String id,
                                  String op,
                                  String path,
                                  String status,
                                  String result,
                                  String errorMessage,
                                  long createdAt,
                                  Long decidedAt) {

    public static WorkspaceApprovalVO of(WorkspaceApproval approval) {
        return new WorkspaceApprovalVO(
                approval.getId(),
                approval.getOp(),
                approval.getTargetPath(),
                approval.getStatus(),
                approval.getResult(),
                approval.getErrorMessage(),
                approval.getCreatedAt() == null ? 0L : approval.getCreatedAt().toEpochSecond(java.time.ZoneOffset.UTC) * 1000,
                approval.getDecidedAt() == null
                        ? null
                        : approval.getDecidedAt().toEpochSecond(java.time.ZoneOffset.UTC) * 1000);
    }
}
