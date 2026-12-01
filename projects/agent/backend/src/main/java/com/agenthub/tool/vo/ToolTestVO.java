package com.agenthub.tool.vo;

import java.util.Map;

/**
 * 工具试用结果，契约见 05 §12.4 POST /tools/{toolName}/test。
 */
public record ToolTestVO(String tool, String status, long durationMs, boolean truncated,
                         Map<String, Object> result) {
}
