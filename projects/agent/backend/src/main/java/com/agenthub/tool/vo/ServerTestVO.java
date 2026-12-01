package com.agenthub.tool.vo;

import java.util.List;

/**
 * 连接测试结果，契约见 05 §12.4 POST /mcp/servers/{id}/test。
 */
public record ServerTestVO(boolean reachable, long latencyMs, List<ToolVO> tools,
                           Integer errorCode, String errorMessage) {
}
