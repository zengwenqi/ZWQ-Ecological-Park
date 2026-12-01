package com.agenthub.conversation.vo;

import java.util.List;

/**
 * 版本列表响应 {@code {items:[VersionBriefVO]}}，契约见 05 §12.2。
 */
public record VersionListVO(List<VersionBriefVO> items) {
}
