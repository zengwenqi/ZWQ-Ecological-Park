package com.agenthub.conversation.vo;

/**
 * 分享访问明细单条记录，契约见 05 §12.26。
 */
public record ShareViewItemVO(
        String id,
        String ip,
        String userAgent,
        String referer,
        Long viewedAt) {
}
