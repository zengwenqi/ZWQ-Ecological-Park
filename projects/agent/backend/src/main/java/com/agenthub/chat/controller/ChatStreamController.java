package com.agenthub.chat.controller;

import com.agenthub.auth.security.AuthPrincipal;
import com.agenthub.chat.stream.ChatStreamService;
import com.agenthub.common.api.Result;
import com.agenthub.conversation.dto.SendMessageRequest;
import org.slf4j.MDC;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/**
 * 对话流式接口，契约见 05 §11、§12.2。
 *
 * <p>方法返回 {@link SseEmitter}，由 Spring MVC 以 {@code text/event-stream} 输出；
 * 流开始前的任何校验失败都会走全局异常处理，返回普通 JSON。</p>
 */
@RestController
@RequestMapping("/conversations")
public class ChatStreamController {

    private final ChatStreamService chatStreamService;

    public ChatStreamController(ChatStreamService chatStreamService) {
        this.chatStreamService = chatStreamService;
    }

    @PostMapping("/{id}/messages/stream")
    public SseEmitter stream(@AuthenticationPrincipal AuthPrincipal principal,
                             @PathVariable("id") String conversationId,
                             @RequestHeader("X-Request-Id") String requestId,
                             @RequestBody SendMessageRequest request) {
        String traceId = MDC.get(Result.TRACE_ID_MDC_KEY);
        return chatStreamService.stream(principal, conversationId, request, requestId, traceId);
    }
}
