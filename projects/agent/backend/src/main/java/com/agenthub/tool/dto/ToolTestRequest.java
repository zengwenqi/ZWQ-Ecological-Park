package com.agenthub.tool.dto;

import java.util.Map;

/**
 * 试用工具入参，契约见 05 §12.4 POST /tools/{toolName}/test。
 */
public record ToolTestRequest(Map<String, Object> arguments) {
}
