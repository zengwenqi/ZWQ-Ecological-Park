package com.agenthub.portal.auth;

import com.agenthub.portal.common.api.Result;
import com.agenthub.portal.common.error.ApiException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseCookie;
import org.springframework.web.bind.annotation.CookieValue;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 门户登录入口：授权码 + PKCE，回调后建立服务端会话。
 *
 * <p>错误一律 302 回前端轻提示，不把内部错误拼进 URL。</p>
 */
@RestController
@RequestMapping("/portal/v1/auth")
public class AuthController {

    private static final Logger log = LoggerFactory.getLogger(AuthController.class);
    private static final String COOKIE_NAME = "PORTAL_SID";

    private final PortalOidcProperties properties;
    private final OidcClientService oidc;
    private final PortalSessionService sessions;

    public AuthController(PortalOidcProperties properties,
                          OidcClientService oidc,
                          PortalSessionService sessions) {
        this.properties = properties;
        this.oidc = oidc;
        this.sessions = sessions;
    }

    public record UserView(String sub, String username, String nickname, String avatar, String role) {
    }

    public record AuthMe(boolean authenticated, UserView user) {
    }

    @GetMapping("/me")
    public Result<AuthMe> me(@CookieValue(name = COOKIE_NAME, required = false) String sid,
                             HttpServletRequest request,
                             HttpServletResponse response) {
        response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");
        requireEnabled();
        if (sid == null || sid.isBlank()) {
            return Result.ok(new AuthMe(false, null));
        }
        PortalSessionService.Session session = sessions.find(sid);
        if (session == null) {
            clearCookie(response, request);
            return Result.ok(new AuthMe(false, null));
        }
        UserView user = new UserView(session.sub(), session.username(), session.nickname(),
                session.avatar(), session.role());
        return Result.ok(new AuthMe(true, user));
    }

    @GetMapping("/oidc/login")
    public void login(@RequestParam(value = "redirect", required = false) String redirect,
                      HttpServletResponse response) throws IOException {
        requireEnabled();
        String location;
        try {
            location = oidc.begin(safeRedirect(redirect));
        } catch (ApiException ex) {
            if (ex.code() == 50301) {
                log.warn("身份服务不可达，无法发起登录");
                response.sendRedirect(errorUrl("unavailable"));
                return;
            }
            throw ex;
        }
        response.sendRedirect(location);
    }

    @GetMapping("/oidc/callback")
    public void callback(@RequestParam(value = "code", required = false) String code,
                         @RequestParam(value = "state", required = false) String state,
                         @RequestParam(value = "error", required = false) String error,
                         HttpServletRequest request,
                         HttpServletResponse response) throws IOException {
        if (!properties.enabled()) {
            response.sendRedirect(errorUrl("unavailable"));
            return;
        }

        OidcClientService.PendingState pending;
        try {
            pending = oidc.pending(state);
        } catch (ApiException ex) {
            log.warn("读取登录状态失败：code={}", ex.code());
            response.sendRedirect(errorUrl("unavailable"));
            return;
        }

        if (error != null && !error.isBlank()) {
            log.info("身份服务拒绝登录：{}", error);
            try {
                oidc.dropState(state);
            } catch (ApiException ignored) {
                // state 清理失败不影响用户回到前端
            }
            response.sendRedirect(errorUrl("access_denied".equals(error) ? "cancelled" : "expired"));
            return;
        }

        try {
            OidcClientService.LoginResult result = oidc.complete(code, state);
            String sid = sessions.create(result.identity());
            setCookie(response, request, sid);
            String after = pending != null && pending.redirectAfter() != null
                    ? pending.redirectAfter() : result.redirectAfter();
            response.sendRedirect(properties.frontendBase() + safeRedirect(after));
        } catch (ApiException ex) {
            log.warn("登录回调失败：code={}, status={}", ex.code(), ex.status());
            response.sendRedirect(errorUrl(ex.status().is5xxServerError() ? "unavailable" : "expired"));
        } catch (RuntimeException ex) {
            log.error("登录回调未预期错误", ex);
            response.sendRedirect(errorUrl("unavailable"));
        }
    }

    @GetMapping("/logout")
    public void logout(@CookieValue(name = COOKIE_NAME, required = false) String sid,
                       HttpServletRequest request,
                       HttpServletResponse response) throws IOException {
        if (sid != null && !sid.isBlank()) {
            try {
                sessions.delete(sid);
            } catch (ApiException ex) {
                log.warn("删除会话失败，仍清理本地 Cookie：code={}", ex.code());
            }
        }
        clearCookie(response, request);

        if (!properties.enabled()) {
            response.sendRedirect(properties.frontendBase() + "/");
            return;
        }
        try {
            response.sendRedirect(oidc.logoutUrl());
        } catch (RuntimeException ex) {
            log.warn("身份中心不可达，已清理本地会话");
            response.sendRedirect(properties.postLogoutRedirectUri());
        }
    }

    private void requireEnabled() {
        if (!properties.enabled()) {
            throw new ApiException(50100, HttpStatus.NOT_IMPLEMENTED, "登录尚未开启");
        }
    }

    private void setCookie(HttpServletResponse response, HttpServletRequest request, String sid) {
        ResponseCookie cookie = ResponseCookie.from(COOKIE_NAME, sid)
                .httpOnly(true)
                .secure(isSecure(request))
                .sameSite("Lax")
                .path("/")
                .maxAge(sessions.ttl())
                .build();
        response.addHeader(HttpHeaders.SET_COOKIE, cookie.toString());
    }

    private void clearCookie(HttpServletResponse response, HttpServletRequest request) {
        ResponseCookie cookie = ResponseCookie.from(COOKIE_NAME, "")
                .httpOnly(true)
                .secure(isSecure(request))
                .sameSite("Lax")
                .path("/")
                .maxAge(0)
                .build();
        response.addHeader(HttpHeaders.SET_COOKIE, cookie.toString());
    }

    private boolean isSecure(HttpServletRequest request) {
        return request.isSecure() || "https".equalsIgnoreCase(request.getHeader("X-Forwarded-Proto"));
    }

    private String safeRedirect(String redirect) {
        if (redirect == null || redirect.isBlank()) {
            return "/";
        }
        String value = redirect.trim();
        if (!value.startsWith("/") || value.startsWith("//") || value.length() > 300) {
            return "/";
        }
        return value;
    }

    private String errorUrl(String reason) {
        return properties.frontendBase() + "/?auth=error&reason="
                + URLEncoder.encode(reason, StandardCharsets.UTF_8);
    }
}
