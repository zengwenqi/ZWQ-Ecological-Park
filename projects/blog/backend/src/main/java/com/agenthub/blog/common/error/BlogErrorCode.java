package com.agenthub.blog.common.error;

/**
 * 博客服务业务码段，与 Agent 控制面的错误码段相互独立。
 */
public enum BlogErrorCode {

    BAD_REQUEST(40000, "参数错误"),
    UNAUTHORIZED(40100, "请先登录"),
    FORBIDDEN(40300, "无权访问"),
    NOT_FOUND(40400, "内容不存在"),
    RATE_LIMITED(42900, "操作太频繁，稍后再试"),
    NOT_IMPLEMENTED(50100, "接口尚未实现"),
    INTERNAL_ERROR(50000, "服务内部错误"),
    SERVICE_UNAVAILABLE(50300, "依赖服务暂时不可用");

    private final int code;
    private final String message;

    BlogErrorCode(int code, String message) {
        this.code = code;
        this.message = message;
    }

    public int getCode() {
        return code;
    }

    public String getMessage() {
        return message;
    }
}
