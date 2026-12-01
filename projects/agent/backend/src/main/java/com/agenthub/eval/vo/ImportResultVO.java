package com.agenthub.eval.vo;

import java.util.List;

/**
 * JSONL 导入响应，契约见 05 §12.6 {@code POST /eval/datasets/{id}/import}。
 */
public record ImportResultVO(int total, int created, List<ImportFailureVO> failed) {
}
