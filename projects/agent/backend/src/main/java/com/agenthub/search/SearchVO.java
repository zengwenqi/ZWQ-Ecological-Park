package com.agenthub.search;

import java.util.List;

/**
 * 全局搜索结果，契约见 05 §12.13。
 */
public record SearchVO(List<Item> items) {

    /**
     * @param type           conversation / message / document
     * @param id             命中对象 ID
     * @param title          会话标题、文档名或消息所属会话标题
     * @param snippet        命中片段，文档标题命中时为空串
     * @param conversationId 会话类命中的跳转 ID
     * @param kbId           文档类命中的知识库 ID
     * @param updatedAt      命中时间（毫秒时间戳）
     */
    public record Item(String type,
                       String id,
                       String title,
                       String snippet,
                       String conversationId,
                       String kbId,
                       long updatedAt) {
    }
}
