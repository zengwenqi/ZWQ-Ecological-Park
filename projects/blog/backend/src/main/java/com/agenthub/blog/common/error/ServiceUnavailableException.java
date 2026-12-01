package com.agenthub.blog.common.error;

/**
 * 依赖的外部服务不可用：例如续期时连不上 Agent 后端。
 */
public class ServiceUnavailableException extends RuntimeException {

    public ServiceUnavailableException(String message) {
        super(message);
    }
}
