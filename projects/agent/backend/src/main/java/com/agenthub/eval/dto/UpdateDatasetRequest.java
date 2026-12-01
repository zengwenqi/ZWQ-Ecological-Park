package com.agenthub.eval.dto;

import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/**
 * 修改评测数据集，契约见 05 §12.6 {@code PATCH /eval/datasets/{id}}。
 */
public record UpdateDatasetRequest(
        @Size(max = 100, message = "名称长度不能超过 100")
        String name,

        @Size(max = 500, message = "说明长度不能超过 500")
        String description,

        @Pattern(regexp = "public|private", message = "可见性仅支持 public 或 private")
        String visibility) {
}
