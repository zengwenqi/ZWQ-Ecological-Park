package com.agenthub.blog.config;

/**
 * 单次请求的身份上下文：由 {@link UserAuthInterceptor} 解析后放入 request attribute。
 *
 * <p>登录用户同时保留 visitorId，便于把浏览器匿名期产生的数据在登录后继续归属；
 * 未登录时 userId 为 null，仅能按 visitorId 识别。</p>
 */
public record UserContext(
        Long userId,
        String username,
        String nickname,
        String role,
        boolean admin,
        String visitorId) {

    public static final String ATTRIBUTE = "blogUserContext";

    public boolean loggedIn() {
        return userId != null;
    }

    public static UserContext guest(String visitorId) {
        return new UserContext(null, null, null, "guest", false, visitorId);
    }
}
