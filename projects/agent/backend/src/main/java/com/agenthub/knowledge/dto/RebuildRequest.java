package com.agenthub.knowledge.dto;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;

/**
 * 重建索引参数，见 05 §12.3；参数只影响新版本，不修改历史切片。
 */
public record RebuildRequest(ChunkOptions chunkOptions, String embeddingModel) {

    public record ChunkOptions(
            @Min(value = 100, message = "childTarget 不能小于 100")
            @Max(value = 1000, message = "childTarget 不能大于 1000")
            Integer childTarget,

            @Min(value = 0, message = "childOverlap 不能小于 0")
            @Max(value = 200, message = "childOverlap 不能大于 200")
            Integer childOverlap) {
    }
}
