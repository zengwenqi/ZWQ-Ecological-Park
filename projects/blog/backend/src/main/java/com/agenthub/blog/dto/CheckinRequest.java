package com.agenthub.blog.dto;

import jakarta.validation.constraints.Size;

public record CheckinRequest(
        @Size(max = 20, message = "昵称最多 20 个字") String nickname
) {
}
