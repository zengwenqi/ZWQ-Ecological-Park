package com.agenthub.blog.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record BarrageCreateRequest(
        @Size(max = 20, message = "昵称最多 20 个字") String nickname,
        @NotBlank(message = "弹幕内容不能为空")
        @Size(max = 60, message = "弹幕最多 60 个字") String content
) {
}
