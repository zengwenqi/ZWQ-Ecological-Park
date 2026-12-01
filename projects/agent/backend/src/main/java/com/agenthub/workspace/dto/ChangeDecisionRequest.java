package com.agenthub.workspace.dto;

/**
 * 变更审阅决策：approve 保留改动，revert 按基线快照还原。
 */
public record ChangeDecisionRequest(String action) {
}
