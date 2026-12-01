package com.agenthub.portal.admin;

import com.agenthub.portal.common.error.ApiException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.HandlerInterceptor;

/**
 * 保护 {@code /portal/v1/admin/**}：本地后台会话或 SSO 管理员会话均可通过。
 *
 * <p>未登录统一返回 401，由前端切回登录框。</p>
 */
@Component
public class AdminAuthInterceptor implements HandlerInterceptor {

    private final AdminIdentityService identities;

    public AdminAuthInterceptor(AdminIdentityService identities) {
        this.identities = identities;
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        AdminIdentityService.Identity identity = identities.resolve(request);
        if (!identity.authenticated()) {
            throw ApiException.unauthorized("请先登录后台");
        }
        request.setAttribute("portal.admin.identity", identity);
        return true;
    }
}
