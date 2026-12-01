package com.agenthub.blog.common.web;

import jakarta.servlet.http.HttpServletRequest;

/**
 * 取真实客户端 IP：优先 X-Forwarded-For 第一段，其次连接地址。
 */
public final class ClientIp {

    private ClientIp() {
    }

    public static String of(HttpServletRequest request) {
        if (request == null) {
            return null;
        }
        String forwarded = request.getHeader("X-Forwarded-For");
        String ip;
        if (forwarded != null && !forwarded.isBlank()) {
            ip = forwarded.split(",")[0].trim();
        } else {
            ip = request.getRemoteAddr();
        }
        if (ip == null) {
            return null;
        }
        return ip.length() <= 64 ? ip : ip.substring(0, 64);
    }
}
