package com.agenthub.eval.vo;

import java.util.List;

/**
 * 批量创建用例响应，契约见 05 §12.6 {@code POST /eval/datasets/{id}/cases}。
 */
public record CaseBatchResultVO(int created, int updated, List<ImportFailureVO> failed) {
}
