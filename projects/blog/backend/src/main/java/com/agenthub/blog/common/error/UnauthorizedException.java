package com.agenthub.blog.common.error;

/**
 * 管理入口鉴权失败：未带口令或口令不正确。
 */
public class UnauthorizedException extends RuntimeException {

    public UnauthorizedException(String message) {
        super(message);
    }
}
