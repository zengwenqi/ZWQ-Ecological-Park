package com.agenthub.workspace.dto;

/**
 * 新建文件夹请求。{@code parentId} 为空表示建在根目录。
 */
public record CreateFolderRequest(String parentId, String name) {
}
