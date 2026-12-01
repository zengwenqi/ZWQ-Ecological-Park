package com.agenthub.blog.common.error;

/**
 * 已登录但权限不足：例如 Agent 账号不是管理员。
 */
public class ForbiddenException extends RuntimeException {

    public ForbiddenException(String message) {
        super(message);
    }
}
