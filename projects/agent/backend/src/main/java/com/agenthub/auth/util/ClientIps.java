package com.agenthub.auth.util;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.util.StringUtils;

/**
 * 客户端真实 IP 解析：优先代理头，兜底 remoteAddr。
 *
 * <p>仅用于登录风控的归属地展示与通知，不作为访问控制的唯一依据
 * （代理头可被伪造，安全判定以设备信任为准）。</p>
 */
public final class ClientIps {

    private ClientIps() {
    }

    public static String resolve(HttpServletRequest request) {
        String forwarded = request.getHeader("X-Forwarded-For");
        if (StringUtils.hasText(forwarded)) {
            // 逗号分隔，最左侧为最初的客户端 IP
            for (String part : forwarded.split(",")) {
                String ip = part.trim();
                if (StringUtils.hasText(ip) && !"unknown".equalsIgnoreCase(ip)) {
                    return ip;
                }
            }
        }
        String realIp = request.getHeader("X-Real-IP");
        if (StringUtils.hasText(realIp) && !"unknown".equalsIgnoreCase(realIp)) {
            return realIp.trim();
        }
        String remote = request.getRemoteAddr();
        return StringUtils.hasText(remote) ? remote : "";
    }
}
