package com.agenthub.common.ratelimit;

import com.agenthub.auth.security.AuthPrincipal;
import com.agenthub.common.api.Result;
import com.agenthub.common.error.ErrorCode;
import com.agenthub.common.web.CachedBodyHttpServletRequest;
import com.agenthub.config.AppProperties;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * 全局限流过滤器，契约见 05 §10.5。
 *
 * <p>按请求特征归类后以用户（未登录按 IP）为作用域计数，响应头回传
 * {@code X-RateLimit-Limit/Remaining/Reset}；超限直接输出 429 + 80003，
 * 并在 {@code data.retryAfterSeconds} 与 {@code Retry-After} 中给出等待秒数。</p>
 *
 * <p>注册在安全链 {@code JwtAuthFilter} 之后，因此可以读到已认证用户；
 * 检索调试接口使用独立限流器（80006），此处跳过避免双重计数。</p>
 */
public class RateLimitFilter extends OncePerRequestFilter {

    private static final Logger log = LoggerFactory.getLogger(RateLimitFilter.class);

    private static final String HEADER_LIMIT = "X-RateLimit-Limit";
    private static final String HEADER_REMAINING = "X-RateLimit-Remaining";
    private static final String HEADER_RESET = "X-RateLimit-Reset";

    private static final Pattern KB_UPLOAD = Pattern.compile("/knowledge-bases/[^/]+/documents");
    private static final Pattern EVAL_IMPORT = Pattern.compile("/eval/datasets/[^/]+/import");
    private static final Pattern CHAT_STREAM = Pattern.compile("/conversations/[^/]+/messages/stream");
    private static final Pattern REGENERATE = Pattern.compile("/messages/[^/]+/regenerate");
    private static final Pattern WORKFLOW_STREAM = Pattern.compile("/workflows/[^/]+/run/stream");
    private static final Pattern WORKFLOW_RERUN = Pattern.compile("/workflow-runs/[^/]+/rerun");

    private final RateLimitService rateLimitService;
    private final AppProperties properties;
    private final ObjectMapper objectMapper;

    public RateLimitFilter(RateLimitService rateLimitService,
                           AppProperties properties,
                           ObjectMapper objectMapper) {
        this.rateLimitService = rateLimitService;
        this.properties = properties;
        this.objectMapper = objectMapper;
    }

    @Override
    protected boolean shouldNotFilterAsyncDispatch() {
        return true;
    }

    @Override
    protected boolean shouldNotFilterErrorDispatch() {
        return true;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request,
                                    HttpServletResponse response,
                                    FilterChain filterChain) throws ServletException, IOException {
        AppProperties.RateLimit config = config();
        if (config == null || !config.enabled()) {
            filterChain.doFilter(request, response);
            return;
        }

        String path = path(request);
        if (!filterable(request, path)) {
            filterChain.doFilter(request, response);
            return;
        }

        Category category = resolve(request, path);
        // 登录类接口需要读取请求体中的账号，缓冲后必须把包装器继续向下传递
        HttpServletRequest effective = category == Category.AUTH ? cachedIfJson(request) : request;
        List<RateLimitService.Decision> decisions = category == Category.AUTH
                ? authDecisions(effective, config.auth())
                : List.of(rateLimitService.hit(category.name().toLowerCase(),
                userScope(request), limitOf(category, config)));

        RateLimitService.Decision primary = decisions.get(0);
        response.setHeader(HEADER_LIMIT, String.valueOf(primary.limit()));
        response.setHeader(HEADER_REMAINING, String.valueOf(primary.remaining()));
        response.setHeader(HEADER_RESET, String.valueOf(primary.resetAt()));

        for (RateLimitService.Decision decision : decisions) {
            if (!decision.allowed()) {
                log.debug("请求被限流 path={} category={} retryAfter={}s",
                        path, category, decision.retryAfterSeconds());
                reject(response, decision);
                return;
            }
        }
        filterChain.doFilter(effective, response);
    }

    private AppProperties.RateLimit config() {
        return properties.rateLimit() == null ? AppProperties.RateLimit.DEFAULT : properties.rateLimit();
    }

    private boolean filterable(HttpServletRequest request, String path) {
        if ("OPTIONS".equalsIgnoreCase(request.getMethod())) {
            return false;
        }
        if (path.equals("/error") || path.startsWith("/system/") || path.startsWith("/actuator")) {
            return false;
        }
        // 检索调试由 DebugRateLimiter 独立计数，避免同一请求被限两次
        return !path.contains("retrieval-debug") && !path.contains("/retrieve/debug");
    }

    private Category resolve(HttpServletRequest request, String path) {
        String method = request.getMethod();
        if (path.equals("/auth/login") || path.equals("/auth/login/verify")
                || path.equals("/auth/register") || path.equals("/auth/refresh")) {
            return Category.AUTH;
        }
        if (path.startsWith("/admin")) {
            return Category.ADMIN;
        }
        if ("POST".equalsIgnoreCase(method)) {
            if (path.equals("/attachments") || KB_UPLOAD.matcher(path).matches()
                    || EVAL_IMPORT.matcher(path).matches()) {
                return Category.UPLOAD;
            }
            if (path.equals("/eval/runs")) {
                return Category.EVAL;
            }
            if (CHAT_STREAM.matcher(path).matches() || REGENERATE.matcher(path).matches()) {
                return Category.CHAT;
            }
            if (WORKFLOW_STREAM.matcher(path).matches() || WORKFLOW_RERUN.matcher(path).matches()) {
                return Category.WRITE;
            }
            return Category.WRITE;
        }
        return "GET".equalsIgnoreCase(method) ? Category.READ : Category.WRITE;
    }

    private int limitOf(Category category, AppProperties.RateLimit config) {
        return switch (category) {
            case AUTH -> config.auth();
            case ADMIN -> config.admin();
            case CHAT -> config.chat();
            case UPLOAD -> config.upload();
            case EVAL -> config.eval();
            case READ -> config.read();
            case WRITE -> config.write();
        };
    }

    /**
     * 登录类接口同时按 IP 与账号计数，任一维度超限即拒绝，避免换账号绕过。
     */
    private List<RateLimitService.Decision> authDecisions(HttpServletRequest request, int limit) {
        String ip = "ip:" + clientIp(request);
        String account = readAccount(request);
        RateLimitService.Decision byIp = rateLimitService.hit("auth-ip", ip, limit);
        if (account == null) {
            return List.of(byIp);
        }
        RateLimitService.Decision byAccount = rateLimitService.hit("auth-account", account, limit);
        return byIp.allowed() ? List.of(byIp, byAccount) : List.of(byIp);
    }

    private HttpServletRequest cachedIfJson(HttpServletRequest request) {
        String contentType = request.getContentType();
        if (contentType == null || !contentType.toLowerCase().contains("json")) {
            return request;
        }
        try {
            return new CachedBodyHttpServletRequest(request);
        } catch (IOException ex) {
            log.debug("登录请求体缓冲失败，仅按 IP 限流 error={}", ex.getMessage());
            return request;
        }
    }

    private String readAccount(HttpServletRequest request) {
        if (!(request instanceof CachedBodyHttpServletRequest cached)) {
            return null;
        }
        try {
            JsonNode node = objectMapper.readTree(cached.getBody());
            String account = node == null ? null : node.path("account").asText(null);
            return account == null || account.isBlank() ? null : account.trim().toLowerCase();
        } catch (Exception ex) {
            log.debug("登录账号解析失败，仅按 IP 限流 error={}", ex.getMessage());
            return null;
        }
    }

    private String userScope(HttpServletRequest request) {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication != null && authentication.getPrincipal() instanceof AuthPrincipal principal) {
            return "user:" + principal.userId();
        }
        return "ip:" + clientIp(request);
    }

    private String clientIp(HttpServletRequest request) {
        String forwarded = request.getHeader("X-Forwarded-For");
        if (forwarded != null && !forwarded.isBlank()) {
            int comma = forwarded.indexOf(',');
            return (comma > 0 ? forwarded.substring(0, comma) : forwarded).trim();
        }
        String realIp = request.getHeader("X-Real-IP");
        if (realIp != null && !realIp.isBlank()) {
            return realIp.trim();
        }
        return request.getRemoteAddr() == null ? "unknown" : request.getRemoteAddr();
    }

    private String path(HttpServletRequest request) {
        String uri = request.getRequestURI();
        String context = request.getContextPath();
        if (context != null && !context.isEmpty() && uri.startsWith(context)) {
            return uri.substring(context.length());
        }
        return uri;
    }

    private void reject(HttpServletResponse response, RateLimitService.Decision decision) throws IOException {
        response.setStatus(ErrorCode.RATE_LIMITED.getHttpStatus().value());
        response.setHeader(HttpHeaders.RETRY_AFTER, String.valueOf(decision.retryAfterSeconds()));
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("retryAfterSeconds", decision.retryAfterSeconds());
        Result<Map<String, Object>> body = new Result<>(
                ErrorCode.RATE_LIMITED.getCode(),
                ErrorCode.RATE_LIMITED.getMessage(),
                data,
                MDC.get(Result.TRACE_ID_MDC_KEY),
                System.currentTimeMillis());
        response.getWriter().write(objectMapper.writeValueAsString(body));
    }

    private enum Category {
        AUTH, READ, WRITE, CHAT, UPLOAD, EVAL, ADMIN
    }
}
