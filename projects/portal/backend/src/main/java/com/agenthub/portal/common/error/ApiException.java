package com.agenthub.portal.common.error;

import org.springframework.http.HttpStatus;

/**
 * 带业务码与 HTTP 状态的异常；message 直接面向用户。
 */
public class ApiException extends RuntimeException {

    private final int code;
    private final HttpStatus status;

    public ApiException(int code, HttpStatus status, String message) {
        super(message);
        this.code = code;
        this.status = status;
    }

    public int code() {
        return code;
    }

    public HttpStatus status() {
        return status;
    }

    public static ApiException badRequest(String message) {
        return new ApiException(40001, HttpStatus.BAD_REQUEST, message);
    }

    public static ApiException unauthorized(String message) {
        return new ApiException(40102, HttpStatus.UNAUTHORIZED, message);
    }

    public static ApiException serviceUnavailable(int code, String message) {
        return new ApiException(code, HttpStatus.SERVICE_UNAVAILABLE, message);
    }
}
