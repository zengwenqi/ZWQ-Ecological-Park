package com.agenthub.tool.dto;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;

/**
 * 模板评分，同一用户重复评分时覆盖旧值。
 */
public record RateTemplateRequest(
        @NotNull(message = "评分不能为空")
        @Min(value = 1, message = "评分需在 1~5 之间")
        @Max(value = 5, message = "评分需在 1~5 之间")
        Integer score) {
}
