package com.agenthub.tool.vo;

import java.util.List;

/**
 * 工具市场响应，契约格式 {@code {items:[ToolVO]}}。
 */
public record ToolListVO(List<ToolVO> items) {
}
