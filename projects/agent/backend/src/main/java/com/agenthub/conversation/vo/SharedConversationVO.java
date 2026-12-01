package com.agenthub.conversation.vo;

import java.util.List;

/**
 * 匿名只读分享视图，不包含用户 ID 等内部字段。
 */
public record SharedConversationVO(
        String title,
        String conversationId,
        Long createdAt,
        int messageCount,
        int viewCount,
        List<SharedMessageVO> messages) {

    /** 分享页消息：仅保留展示所需字段 */
    public record SharedMessageVO(
            String id,
            String role,
            String content,
            Long createdAt,
            List<CitationVO> citations) {
    }
}
