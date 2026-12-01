package com.agenthub.blog.config;

import com.agenthub.blog.common.error.ForbiddenException;
import com.agenthub.blog.common.error.UnauthorizedException;
import com.agenthub.blog.entity.BlogUser;
import com.agenthub.blog.service.UserService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.stereotype.Component;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerInterceptor;

/**
 * 统一身份解析：解析 Bearer access token 或 X-Visitor-Id，写入 {@link UserContext}。
 *
 * <p>只对标注了 {@link RequireLogin} / {@link RequireAdmin} 的接口强制拦截；
 * 公开接口即使带了失效令牌也不会报错，按访客处理，避免过期 token 污染正常浏览。</p>
 */
@Component
public class UserAuthInterceptor implements HandlerInterceptor {

    private static final String VISITOR_HEADER = "X-Visitor-Id";
    private static final int VISITOR_MAX_LENGTH = 64;

    private final BlogJwtVerifier jwtVerifier;
    private final UserService userService;
    private final boolean devBypass;

    public UserAuthInterceptor(BlogJwtVerifier jwtVerifier,
                               UserService userService,
                               @Value("${blog.admin.dev-bypass:false}") boolean devBypass) {
        this.jwtVerifier = jwtVerifier;
        this.userService = userService;
        this.devBypass = devBypass;
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        if (!(handler instanceof HandlerMethod method)) {
            return true;
        }
        boolean requireAdmin = hasAnnotation(method, RequireAdmin.class);
        boolean requireLogin = requireAdmin || hasAnnotation(method, RequireLogin.class);
        String visitorId = normalizeVisitor(request.getHeader(VISITOR_HEADER));

        UserContext context = null;

        String authorization = request.getHeader(HttpHeaders.AUTHORIZATION);
        if (context == null && authorization != null && !authorization.isBlank()) {
            try {
                BlogJwtVerifier.Principal principal = jwtVerifier.verifyAnyRole(authorization);
                BlogUser user = userService.syncToken(String.valueOf(principal.userId()), principal.username(), principal.role());
                if (user != null) {
                    context = new UserContext(user.getId(), user.getUsername(), user.getNickname(),
                            user.getRole(), UserService.ROLE_ADMIN.equals(user.getRole()), visitorId);
                } else {
                    context = new UserContext(null, principal.username(), principal.username(),
                            principal.role(), principal.admin(), visitorId);
                }
            } catch (UnauthorizedException ex) {
                // dev-bypass 下允许坏令牌继续走兜底身份，生产环境仍然直接拒绝
                if (requireLogin && !devBypass) {
                    throw ex;
                }
            }
        }

        if (context == null && devBypass && requireLogin) {
            // 本地未启动 Agent 时的兜底身份；带真实令牌时优先按令牌解析，避免「写进去的和读出来的不是同一个人」
            context = new UserContext(1L, "dev-admin", "开发模式", UserService.ROLE_ADMIN, true, visitorId);
        }

        if (context == null) {
            if (requireLogin) {
                throw new UnauthorizedException("请先登录");
            }
            context = UserContext.guest(visitorId);
        }
        if (requireLogin && !context.loggedIn()) {
            throw new UnauthorizedException("请先登录");
        }
        if (requireAdmin && !context.admin()) {
            throw new ForbiddenException("仅站长可执行该操作");
        }

        request.setAttribute(UserContext.ATTRIBUTE, context);
        return true;
    }

    private boolean hasAnnotation(HandlerMethod method, Class<? extends java.lang.annotation.Annotation> type) {
        return method.hasMethodAnnotation(type) || method.getBeanType().isAnnotationPresent(type);
    }

    private String normalizeVisitor(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.length() > VISITOR_MAX_LENGTH ? trimmed.substring(0, VISITOR_MAX_LENGTH) : trimmed;
    }
}
