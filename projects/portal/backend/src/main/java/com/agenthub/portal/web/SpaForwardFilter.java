package com.agenthub.portal.web;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * SPA 兜底：非 API、非静态资源的 GET 请求转给 index.html。
 * 开发态前端由 Vite 提供，本过滤器只在生产静态托管时生效。
 */
@Component
public class SpaForwardFilter extends OncePerRequestFilter {

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        if (!"GET".equalsIgnoreCase(request.getMethod())) {
            return true;
        }
        String path = request.getRequestURI();
        return path.startsWith("/portal/")
                || path.startsWith("/assets/")
                || path.startsWith("/favicon")
                || "/error".equals(path)
                || path.contains(".");
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                                    FilterChain filterChain) throws ServletException, IOException {
        request.getRequestDispatcher("/index.html").forward(request, response);
    }
}
