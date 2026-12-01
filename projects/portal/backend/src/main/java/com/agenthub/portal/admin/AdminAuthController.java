package com.agenthub.portal.admin;

import com.agenthub.portal.common.api.Result;
import com.agenthub.portal.common.error.ApiException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseCookie;
import org.springframework.web.bind.annotation.CookieValue;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 后台登录：本地账号密码，或复用统一身份中 {@code role=admin} 的会话。
 *
 * <p>本地通道签发的 HttpOnly Cookie 与前台 OIDC 会话互不影响。</p>
 */
@RestController
@RequestMapping("/portal/v1/admin/auth")
public class AdminAuthController {

    private final AdminSessionService sessions;
    private final AdminIdentityService identities;

    public AdminAuthController(AdminSessionService sessions, AdminIdentityService identities) {
        this.sessions = sessions;
        this.identities = identities;
    }

    public record LoginRequest(String username, String password) {
    }

    public record AdminUser(boolean authenticated, String username, String nickname,
                            String avatar, String role, String source) {

        static AdminUser of(AdminIdentityService.Identity identity) {
            return new AdminUser(identity.authenticated(), identity.username(), identity.nickname(),
                    identity.avatar(), identity.role(), identity.source());
        }
    }

    @PostMapping("/login")
    public Result<AdminUser> login(@RequestBody(required = false) LoginRequest body,
                                   HttpServletRequest request,
                                   HttpServletResponse response) {
        if (body == null || !sessions.verify(body.username(), body.password())) {
            throw new ApiException(40101, HttpStatus.UNAUTHORIZED, "账号或密码不正确");
        }
        String token = sessions.create();
        response.addHeader(HttpHeaders.SET_COOKIE, cookie(token, sessions.ttl().toSeconds(), request).toString());
        String name = sessions.username();
        return Result.ok(new AdminUser(true, name, name, null, AdminIdentityService.ROLE_ADMIN,
                AdminIdentityService.SOURCE_LOCAL));
    }

    @PostMapping("/logout")
    public Result<AdminUser> logout(@CookieValue(name = AdminSessionService.COOKIE_NAME, required = false) String token,
                                    HttpServletRequest request,
                                    HttpServletResponse response) {
        sessions.invalidate(token);
        response.addHeader(HttpHeaders.SET_COOKIE, cookie("", 0, request).toString());
        return Result.ok(new AdminUser(false, null, null, null, null, null));
    }

    @GetMapping("/me")
    public Result<AdminUser> me(HttpServletRequest request, HttpServletResponse response) {
        response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");
        return Result.ok(AdminUser.of(identities.resolve(request)));
    }

    private ResponseCookie cookie(String value, long maxAgeSeconds, HttpServletRequest request) {
        return ResponseCookie.from(AdminSessionService.COOKIE_NAME, value)
                .httpOnly(true)
                .secure(request.isSecure() || "https".equalsIgnoreCase(request.getHeader("X-Forwarded-Proto")))
                .sameSite("Lax")
                .path("/portal")
                .maxAge(maxAgeSeconds)
                .build();
    }
}
