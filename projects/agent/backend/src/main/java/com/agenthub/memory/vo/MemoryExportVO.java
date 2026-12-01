package com.agenthub.memory.vo;

import java.util.List;

/**
 * 记忆导出内容，契约见 05 §12.5 M-06。
 */
public record MemoryExportVO(long exportedAt, String userId, List<MemoryVO> items) {
}
