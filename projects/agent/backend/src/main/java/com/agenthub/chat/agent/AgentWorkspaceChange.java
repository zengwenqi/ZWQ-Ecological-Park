package com.agenthub.chat.agent;

/**
 * 智能体工作空间文件变更摘要，由智能面发回后转发给前端刷新右侧看板。
 *
 * @param changeId       变更标识
 * @param conversationId 来源会话
 * @param op             create / modify / delete
 * @param path           相对绑定目录的目标路径
 * @param status         pending / reverted
 * @param additions      新增行数
 * @param deletions      删除行数
 * @param revertible     是否可按基线还原
 */
public record AgentWorkspaceChange(String changeId,
                                   String conversationId,
                                   String op,
                                   String path,
                                   String status,
                                   int additions,
                                   int deletions,
                                   boolean revertible) {
}
