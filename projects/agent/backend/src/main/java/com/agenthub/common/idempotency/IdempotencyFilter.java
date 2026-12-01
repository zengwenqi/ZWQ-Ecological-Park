package com.agenthub.common.idempotency;

import com.agenthub.auth.security.AuthPrincipal;
import com.agenthub.common.api.Result;
import com.agenthub.common.error.ErrorCode;
import com.agenthub.common.web.CachedBodyHttpServletRequest;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.http.MediaType;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.util.ContentCachingResponseWrapper;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.regex.Pattern;

/**
 * 幂等过滤器，覆盖契约 §10.4 要求携带 {@code X-Request-Id} 的创建类接口。
 *
 * <p>只处理 JSON 类写接口；流式接口（对话、工作流）由服务端在流结束时缓存帧并自行重放，
 * 因为响应体需要边生成边输出，不能用缓冲包装器。</p>
 */
public class IdempotencyFilter extends OncePerRequestFilter {

    private static final Logger log = LoggerFactory.getLogger(IdempotencyFilter.class);

    private static final String HEADER_REQUEST_ID = "X-Request-Id";
    private static final String HEADER_REPLAY = "X-Idempotent-Replay";

    private static final List<String> EXACT_PATHS = List.of("/conversations", "/eval/runs");
    private static final List<Pattern> UPLOAD_PATHS = List.of(
            Pattern.compile("/attachments"),
            Pattern.compile("/knowledge-bases/[^/]+/documents"),
            Pattern.compile("/eval/datasets/[^/]+/import"));

    private final IdempotencyService idempotencyService;
    private final ObjectMapper objectMapper;

    public IdempotencyFilter(IdempotencyService idempotencyService, ObjectMapper objectMapper) {
        this.idempotencyService = idempotencyService;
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
        String path = path(request);
        if (!"POST".equalsIgnoreCase(request.getMethod()) || !isIdempotentPath(path)) {
            filterChain.doFilter(request, response);
            return;
        }
        String requestId = request.getHeader(HEADER_REQUEST_ID);
        String userId = userId();
        if (requestId == null || requestId.isBlank() || userId == null) {
            filterChain.doFilter(request, response);
            return;
        }

        boolean multipart = isMultipart(request);
        HttpServletRequest effective = request;
        String hash = null;
        if (!multipart) {
            try {
                CachedBodyHttpServletRequest cached = new CachedBodyHttpServletRequest(request);
                effective = cached;
                hash = idempotencyService.hash(request.getMethod() + " " + path + " " + cached.getBodyAsString());
            } catch (IOException ex) {
                log.debug("请求体缓冲失败，跳过多重体校验 path={} error={}", path, ex.getMessage());
            }
        }

        IdempotencyService.Begin begin = idempotencyService.begin(userId, requestId, hash);
        switch (begin.outcome()) {
            case CONFLICT -> {
                writeError(response, ErrorCode.IDEMPOTENT_CONFLICT);
                return;
            }
            case IN_PROGRESS -> {
                writeError(response, ErrorCode.IDEMPOTENT_IN_PROGRESS);
                return;
            }
            case REPLAY -> {
                replay(response, begin);
                return;
            }
            default -> {
                // 继续执行首次请求
            }
        }

        ContentCachingResponseWrapper wrapper = new ContentCachingResponseWrapper(response);
        try {
            filterChain.doFilter(effective, wrapper);
        } catch (ServletException | IOException | RuntimeException ex) {
            idempotencyService.abandon(userId, requestId);
            throw ex;
        }
        try {
            int status = wrapper.getStatus();
            if (status >= 200 && status < 300) {
                String body = new String(wrapper.getContentAsByteArray(), StandardCharsets.UTF_8);
                String contentType = wrapper.getContentType() == null
                        ? MediaType.APPLICATION_JSON_VALUE : wrapper.getContentType();
                idempotencyService.completeJson(userId, requestId, hash, status, contentType, body);
            } else {
                // 失败不缓存，允许客户端用同一 requestId 修正后重试
                idempotencyService.abandon(userId, requestId);
            }
        } finally {
            wrapper.copyBodyToResponse();
        }
    }

    private boolean isIdempotentPath(String path) {
        if (EXACT_PATHS.contains(path)) {
            return true;
        }
        return UPLOAD_PATHS.stream().anyMatch(pattern -> pattern.matcher(path).matches());
    }

    private boolean isMultipart(HttpServletRequest request) {
        String contentType = request.getContentType();
        return contentType != null && contentType.toLowerCase().contains("multipart/form-data");
    }

    private void replay(HttpServletResponse response, IdempotencyService.Begin begin) throws IOException {
        response.setStatus(begin.status() == null ? HttpServletResponse.SC_OK : begin.status());
        response.setHeader(HEADER_REPLAY, "true");
        response.setContentType(begin.contentType() == null
                ? MediaType.APPLICATION_JSON_VALUE : begin.contentType());
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.getWriter().write(begin.body() == null ? "" : begin.body());
    }

    private void writeError(HttpServletResponse response, ErrorCode errorCode) throws IOException {
        response.setStatus(errorCode.getHttpStatus().value());
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        Result<Void> body = new Result<>(errorCode.getCode(), errorCode.getMessage(), null,
                MDC.get(Result.TRACE_ID_MDC_KEY), System.currentTimeMillis());
        response.getWriter().write(objectMapper.writeValueAsString(body));
    }

    private String userId() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication != null && authentication.getPrincipal() instanceof AuthPrincipal principal) {
            return principal.userId();
        }
        return null;
    }

    private String path(HttpServletRequest request) {
        String uri = request.getRequestURI();
        String context = request.getContextPath();
        if (context != null && !context.isEmpty() && uri.startsWith(context)) {
            return uri.substring(context.length());
        }
        return uri;
    }
}
