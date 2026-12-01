package com.agenthub.config;

import com.agenthub.common.api.Result;
import com.agenthub.common.error.ErrorCode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

/**
 * 在安全过滤器链内输出统一响应。此时请求尚未进入 Controller，
 * 因此无法复用 {@code @RestControllerAdvice}。
 */
@Component
public class SecurityResponseWriter {

    private final ObjectMapper objectMapper;

    public SecurityResponseWriter(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    public void write(HttpServletResponse response, HttpStatus status, ErrorCode errorCode) throws IOException {
        write(response, status, errorCode, errorCode.getMessage());
    }

    public void write(HttpServletResponse response, HttpStatus status, ErrorCode errorCode, String message)
            throws IOException {
        if (response.isCommitted()) {
            return;
        }
        response.setStatus(status.value());
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        objectMapper.writeValue(response.getWriter(), Result.error(errorCode.getCode(), message));
    }
}
