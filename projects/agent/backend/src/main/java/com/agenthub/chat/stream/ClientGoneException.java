package com.agenthub.chat.stream;

/**
 * 客户端已断开：用于中止上游生成，避免继续写帧与计费。
 */
public class ClientGoneException extends RuntimeException {

    public ClientGoneException(String message, Throwable cause) {
        super(message, cause);
    }

    public ClientGoneException() {
        super("客户端已断开");
    }
}
