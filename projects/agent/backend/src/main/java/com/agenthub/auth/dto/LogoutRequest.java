package com.agenthub.auth.dto;

/**
 * 登出请求体可空；携带 refreshToken 时只注销该设备，否则注销该用户全部会话。
 */
public record LogoutRequest(String refreshToken) {
}
