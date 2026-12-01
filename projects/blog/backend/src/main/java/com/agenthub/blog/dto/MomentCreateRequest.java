package com.agenthub.blog.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.util.List;

public record MomentCreateRequest(
        @NotBlank(message = "动态内容不能为空")
        @Size(max = 2000, message = "动态最多 2000 字")
        String content,
        @Size(max = 9, message = "最多 9 张图片")
        List<String> images,
        @Size(max = 32, message = "心情最多 32 字")
        String mood
) {
}
