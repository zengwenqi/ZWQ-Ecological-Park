package com.agenthub.sso.common;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.Locale;

/**
 * 身份中心自身接口的同源校验。
 *
 * <p>会话放在 HttpOnly Cookie 里，浏览器会自动带上；如果不想额外引入整套 CSRF 令牌，
 * 至少要拒绝带有外站 Origin 的写请求。GET 不受影响，读接口本身不含副作用。</p>
 */
@Component
public class SameOriginFilter extends OncePerRequestFilter {

    /**
     * 开发模式（sso.security.dev-mode / 环境变量 SSO_DEV_MODE）：
     * 放开请求来源校验，方便手机等局域网设备通过前端 dev 服务器的 IP 访问。
     * 生产环境必须保持 false。
     */
    private final boolean devMode;

    public SameOriginFilter(@Value("${sso.security.dev-mode:false}") boolean devMode) {
        this.devMode = devMode;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return !request.getRequestURI().startsWith("/api/");
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String method = request.getMethod().toUpperCase(Locale.ROOT);
        if ("GET".equals(method) || "HEAD".equals(method) || "OPTIONS".equals(method)) {
            chain.doFilter(request, response);
            return;
        }
        String origin = request.getHeader("Origin");
        if (!StringUtils.hasText(origin)) {
            chain.doFilter(request, response);
            return;
        }
        if (devMode) {
            // 开发模式：不校验来源 IP，允许局域网/手机调试访问
            chain.doFilter(request, response);
            return;
        }
        if (!sameOrigin(origin, request)) {
            response.setStatus(HttpServletResponse.SC_FORBIDDEN);
            response.setContentType(MediaType.APPLICATION_JSON_VALUE);
            response.setCharacterEncoding(StandardCharsets.UTF_8.name());
            response.getWriter().write("{\"error\":\"forbidden\",\"error_description\":\"请求来源不合法\"}");
            return;
        }
        chain.doFilter(request, response);
    }

    private boolean sameOrigin(String origin, HttpServletRequest request) {
        try {
            URI uri = URI.create(origin);
            String host = request.getHeader("Host");
            if (host == null) {
                return false;
            }
            String port = uri.getPort() > 0 ? ":" + uri.getPort() : "";
            String originHost = uri.getHost() + port;
            if (host.equalsIgnoreCase(originHost)) {
                return true;
            }
            // 本机开发场景：vite dev 代理会改写 Host，页面与后端都在 loopback 上，
            // 只要两边都是回环地址就放行，避免 8071 调 8070 时被同源校验误伤。
            return isLoopback(host) && isLoopback(originHost);
        } catch (RuntimeException ex) {
            return false;
        }
    }

    private boolean isLoopback(String hostWithPort) {
        String host = hostWithPort;
        int colon = hostWithPort.lastIndexOf(':');
        if (colon > 0) {
            host = hostWithPort.substring(0, colon);
        }
        host = host.replace("[", "").replace("]", "");
        return "localhost".equalsIgnoreCase(host) || "127.0.0.1".equals(host)
                || "0:0:0:0:0:0:0:1".equals(host) || "106.75.62.105".equals(host);
    }
}
