package com.agenthub.eval.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * 发起评测运行，契约见 05 §12.6 {@code POST /eval/runs}。
 */
public record CreateRunRequest(
        @NotBlank(message = "数据集不能为空")
        String datasetId,

        @Size(max = 100, message = "运行名称长度不能超过 100")
        String name,

        EvalRunConfig config) {
}
