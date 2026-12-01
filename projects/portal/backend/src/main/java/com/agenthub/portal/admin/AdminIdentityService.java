package com.agenthub.portal.admin;

import com.agenthub.portal.auth.PortalSessionService;
import com.agenthub.portal.common.error.ApiException;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.stereotype.Service;

/**
 * 后台身份解析：本地后台账号与统一身份（SSO）两条通道并存。
 *
 * <p>SSO 通道只认 {@code role=admin} 的会话，其他角色一律按未登录处理。
 * Redis 故障只影响 SSO 通道，本地账号仍可进入后台。</p>
 */
@Service
public class AdminIdentityService {

    /** 门户前台 OIDC 会话 Cookie，与 AuthController 保持一致 */
    public static final String SSO_COOKIE_NAME = "PORTAL_SID";
    public static final String SOURCE_LOCAL = "local";
    public static final String SOURCE_SSO = "sso";
    public static final String ROLE_ADMIN = "admin";

    private final AdminSessionService localSessions;
    private final PortalSessionService portalSessions;

    public AdminIdentityService(AdminSessionService localSessions, PortalSessionService portalSessions) {
        this.localSessions = localSessions;
        this.portalSessions = portalSessions;
    }

    public record Identity(boolean authenticated, String username, String nickname,
                           String avatar, String role, String source) {

        public static Identity guest() {
            return new Identity(false, null, null, null, null, null);
        }
    }

    public Identity resolve(HttpServletRequest request) {
        String localToken = cookie(request, AdminSessionService.COOKIE_NAME);
        if (localSessions.valid(localToken)) {
            String name = localSessions.username();
            return new Identity(true, name, name, null, ROLE_ADMIN, SOURCE_LOCAL);
        }

        String sid = cookie(request, SSO_COOKIE_NAME);
        if (sid == null || sid.isBlank()) {
            return Identity.guest();
        }
        PortalSessionService.Session session;
        try {
            session = portalSessions.find(sid);
        } catch (ApiException ex) {
            // 登录服务不可用时退化为未登录，避免后台整站 503
            return Identity.guest();
        }
        if (session == null || !ROLE_ADMIN.equalsIgnoreCase(session.role())) {
            return Identity.guest();
        }
        String nickname = session.nickname() == null || session.nickname().isBlank()
                ? session.username() : session.nickname();
        return new Identity(true, session.username(), nickname, session.avatar(),
                ROLE_ADMIN, SOURCE_SSO);
    }

    private static String cookie(HttpServletRequest request, String name) {
        Cookie[] cookies = request.getCookies();
        if (cookies == null) {
            return null;
        }
        for (Cookie cookie : cookies) {
            if (name.equals(cookie.getName())) {
                return cookie.getValue();
            }
        }
        return null;
    }
}
