package com.agenthub.common.api;

import java.util.List;

/**
 * 页码分页响应，见 05 契约 §10.3。
 */
public record PageResult<T>(List<T> items, long total, int page, int size) {
}
