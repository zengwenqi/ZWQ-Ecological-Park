package com.agenthub.user.dto;

import jakarta.validation.constraints.Size;

/**
 * 修改资料请求，字段均可选，仅更新提供的字段（契约 §12.1）。
 */
public record UpdateProfileRequest(
        @Size(max = 64, message = "昵称不能超过 64 个字符") String nickname,
        @Size(max = 512, message = "头像地址不能超过 512 个字符") String avatarUrl) {
}
