package com.agenthub.tool.vo;

import java.util.List;

/**
 * 工具同步结果，契约见 05 §12.4 POST /mcp/servers/{id}/sync。
 */
public record ServerSyncVO(List<ToolVO> tools, long syncedAt) {
}
