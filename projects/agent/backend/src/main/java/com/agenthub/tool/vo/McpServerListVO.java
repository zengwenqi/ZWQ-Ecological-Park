package com.agenthub.tool.vo;

import java.util.List;

/**
 * 列表响应，契约格式 {@code {items:[...]}}。
 */
public record McpServerListVO(List<McpServerVO> items) {
}
