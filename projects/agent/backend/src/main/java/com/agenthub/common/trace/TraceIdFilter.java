package com.agenthub.common.trace;

import com.agenthub.common.api.Result;
import com.agenthub.common.util.Ulid;
import jakarta.servlet.Filter;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletRequest;
import jakarta.servlet.ServletResponse;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.MDC;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.io.IOException;
import java.util.regex.Pattern;

/**
 * 链路标识过滤器：接收或生成 X-Trace-Id，写入 MDC 并回传响应头。
 *
 * <p>注册在过滤器链最前端，确保安全过滤器与异常处理阶段都能取到 traceId。</p>
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public class TraceIdFilter implements Filter {

    private static final String HEADER = "X-Trace-Id";
    private static final Pattern VALID_TRACE_ID = Pattern.compile("[A-Za-z0-9_-]{8,64}");

    @Override
    public void doFilter(ServletRequest request, ServletResponse response, FilterChain chain)
            throws IOException, ServletException {
        String traceId = resolveTraceId((HttpServletRequest) request);
        MDC.put(Result.TRACE_ID_MDC_KEY, traceId);
        ((HttpServletResponse) response).setHeader(HEADER, traceId);
        try {
            chain.doFilter(request, response);
        } finally {
            MDC.remove(Result.TRACE_ID_MDC_KEY);
        }
    }

    private String resolveTraceId(HttpServletRequest request) {
        String incoming = request.getHeader(HEADER);
        if (StringUtils.hasText(incoming) && VALID_TRACE_ID.matcher(incoming).matches()) {
            return incoming;
        }
        return Ulid.generate();
    }
}
