package com.agenthub.common.api;

import com.agenthub.common.error.ErrorCode;
import com.agenthub.common.util.Ulid;
import org.slf4j.MDC;

/**
 * 统一响应结构，见 05 契约 §10.2。
 *
 * @param code      0 成功，非 0 业务错误
 * @param message   可直接展示的中文提示
 * @param data      业务数据
 * @param traceId   链路标识，同时由 {@code TraceIdFilter} 写入响应头
 * @param timestamp 服务端时间戳（毫秒）
 */
public record Result<T>(int code, String message, T data, String traceId, long timestamp) {

    public static final String TRACE_ID_MDC_KEY = "traceId";

    public static <T> Result<T> ok(T data) {
        return new Result<>(0, "ok", data, currentTraceId(), System.currentTimeMillis());
    }

    public static Result<Void> ok() {
        return ok(null);
    }

    public static <T> Result<T> error(ErrorCode errorCode) {
        return error(errorCode.getCode(), errorCode.getMessage());
    }

    public static <T> Result<T> error(ErrorCode errorCode, String message) {
        return error(errorCode.getCode(), message);
    }

    public static <T> Result<T> error(int code, String message) {
        return new Result<>(code, message, null, currentTraceId(), System.currentTimeMillis());
    }

    private static String currentTraceId() {
        String traceId = MDC.get(TRACE_ID_MDC_KEY);
        return traceId != null ? traceId : Ulid.generate();
    }
}
