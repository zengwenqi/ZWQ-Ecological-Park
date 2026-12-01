package com.agenthub.eval.dto;

import java.util.List;

/**
 * 批量创建用例，单次不超过 100 条，契约见 05 §12.6。
 */
public record CreateCasesRequest(List<CaseInput> cases) {
}
