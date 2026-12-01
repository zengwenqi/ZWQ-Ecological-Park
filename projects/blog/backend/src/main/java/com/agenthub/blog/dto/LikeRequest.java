package com.agenthub.blog.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record LikeRequest(
        @NotBlank(message = "targetType 不能为空")
        @Size(max = 16, message = "targetType 过长")
        String targetType,

        @NotBlank(message = "targetId 不能为空")
        @Size(max = 64, message = "targetId 过长")
        String targetId
) {
}
