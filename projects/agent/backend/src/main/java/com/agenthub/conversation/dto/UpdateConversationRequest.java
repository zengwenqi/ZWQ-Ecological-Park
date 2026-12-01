package com.agenthub.conversation.dto;

import java.util.List;

/**
 * 更新会话请求，字段均可选，仅更新提供的字段。
 *
 * <p>{@code tags} 为会话标签（最多 5 个，传空数组表示清空）；{@code archived} 控制归档；
 * {@code defaultMode} 为会话默认路由模式，仅接受 auto / fast / deep；
 * {@code defaultModelId} 为会话默认自定义模型，传空串表示清空；
 * {@code workspaceNodeId} 为会话绑定的工作空间目录，传空串表示解绑。</p>
 */
public record UpdateConversationRequest(String title, Boolean pinned, List<String> tags, Boolean archived,
                                        String defaultMode, String defaultModelId, String workspaceNodeId) {
}
