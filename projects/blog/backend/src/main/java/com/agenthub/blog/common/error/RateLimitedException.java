package com.agenthub.blog.common.error;

/**
 * 触发频率限制时抛出，统一映射为 42900。
 */
public class RateLimitedException extends RuntimeException {

    public RateLimitedException(String message) {
        super(message);
    }
}
