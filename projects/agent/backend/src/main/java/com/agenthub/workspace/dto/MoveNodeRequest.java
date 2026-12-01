package com.agenthub.workspace.dto;

/**
 * 移动节点请求：parentId 为空表示移动到根目录。
 */
public record MoveNodeRequest(String parentId) {
}
