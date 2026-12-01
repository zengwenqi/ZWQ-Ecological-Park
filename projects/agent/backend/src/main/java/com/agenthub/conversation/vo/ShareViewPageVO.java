package com.agenthub.conversation.vo;

import java.util.List;

/**
 * 分享访问明细分页，契约见 05 §12.26。
 *
 * <p>按访问时间倒序，{@code total} 为当前分享的明细总条数。</p>
 */
public record ShareViewPageVO(
        List<ShareViewItemVO> items,
        long total,
        int page,
        int size) {
}
