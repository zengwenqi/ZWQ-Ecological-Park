package com.agenthub.blog.dto;

import jakarta.validation.constraints.NotBlank;

public record AuthRefreshRequest(
        @NotBlank(message = "缺少 refresh token")
        String refreshToken) {
}
