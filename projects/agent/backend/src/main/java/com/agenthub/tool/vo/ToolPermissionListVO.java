package com.agenthub.tool.vo;

import java.util.List;

/**
 * 授权列表响应，契约格式 {@code {items:[...]}}。
 */
public record ToolPermissionListVO(List<ToolPermissionVO> items) {
}
