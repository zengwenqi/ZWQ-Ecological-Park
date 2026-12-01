package com.agenthub.workspace.vo;

/**
 * 变更详情：摘要 + 行级 diff。
 */
public record WorkspaceChangeDetailVO(WorkspaceChangeVO change, WorkspaceDiffVO diff) {
}
