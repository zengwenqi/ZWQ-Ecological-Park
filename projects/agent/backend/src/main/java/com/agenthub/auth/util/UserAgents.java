package com.agenthub.auth.util;

import org.springframework.util.StringUtils;

/**
 * User-Agent 归纳：压缩为「浏览器 · 操作系统」风格的设备名，用于信任设备列表展示。
 */
public final class UserAgents {

    private static final String UNKNOWN = "未知设备";

    private UserAgents() {
    }

    public static String summarize(String userAgent) {
        if (!StringUtils.hasText(userAgent)) {
            return UNKNOWN;
        }
        String browser = detectBrowser(userAgent);
        String os = detectOs(userAgent);
        return browser + " · " + os;
    }

    private static String detectBrowser(String ua) {
        // 按优先级匹配，避免 Edg/OPR 被误报为 Chrome/Safari
        if (ua.contains("Edg/") || ua.contains("Edge/")) {
            return "Edge";
        }
        if (ua.contains("OPR/") || ua.contains("Opera")) {
            return "Opera";
        }
        if (ua.contains("Chrome/") && !ua.contains("Chromium/")) {
            return "Chrome";
        }
        if (ua.contains("Chromium/")) {
            return "Chromium";
        }
        if (ua.contains("Firefox/")) {
            return "Firefox";
        }
        if (ua.contains("Safari/") && ua.contains("Version/")) {
            return "Safari";
        }
        if (ua.contains("MSIE") || ua.contains("Trident/")) {
            return "IE";
        }
        return "未知浏览器";
    }

    private static String detectOs(String ua) {
        if (ua.contains("Windows")) {
            return "Windows";
        }
        if (ua.contains("iPhone") || ua.contains("iPad")) {
            return ua.contains("iPad") ? "iPad" : "iPhone";
        }
        if (ua.contains("Android")) {
            return "Android";
        }
        if (ua.contains("Mac OS X") || ua.contains("Macintosh")) {
            return "macOS";
        }
        if (ua.contains("Linux") || ua.contains("X11")) {
            return "Linux";
        }
        return "未知系统";
    }
}
