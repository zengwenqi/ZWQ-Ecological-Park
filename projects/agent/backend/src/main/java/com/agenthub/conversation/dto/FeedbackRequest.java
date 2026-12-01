package com.agenthub.conversation.dto;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/**
 * 消息反馈请求，契约见 05 §12.2。
 */
public record FeedbackRequest(
        @NotNull(message = "rating 不能为空")
        @Min(value = -1, message = "rating 仅支持 -1、0、1")
        @Max(value = 1, message = "rating 仅支持 -1、0、1")
        Integer rating,

        @Size(max = 500, message = "评价原因不能超过 500 个字符")
        String reason) {
}
