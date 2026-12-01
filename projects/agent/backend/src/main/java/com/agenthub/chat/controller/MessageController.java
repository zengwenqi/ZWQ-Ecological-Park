package com.agenthub.chat.controller;

import com.agenthub.auth.security.AuthPrincipal;
import com.agenthub.chat.stream.ChatStreamService;
import com.agenthub.common.api.Result;
import com.agenthub.conversation.dto.FeedbackRequest;
import com.agenthub.conversation.dto.RegenerateRequest;
import com.agenthub.conversation.dto.SwitchVersionRequest;
import com.agenthub.conversation.service.MessageService;
import com.agenthub.conversation.vo.FeedbackResultVO;
import com.agenthub.conversation.vo.MessageVO;
import com.agenthub.conversation.vo.StopVO;
import com.agenthub.conversation.vo.VersionListVO;
import jakarta.validation.Valid;
import org.slf4j.MDC;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/**
 * 消息级操作：停止、重新生成、反馈，契约见 05 §12.2。
 */
@RestController
@RequestMapping("/messages")
public class MessageController {

    private final ChatStreamService chatStreamService;
    private final MessageService messageService;

    public MessageController(ChatStreamService chatStreamService, MessageService messageService) {
        this.chatStreamService = chatStreamService;
        this.messageService = messageService;
    }

    @PostMapping("/{id}/stop")
    public Result<StopVO> stop(@AuthenticationPrincipal AuthPrincipal principal,
                               @PathVariable("id") String messageId) {
        return Result.ok(chatStreamService.stop(principal, messageId));
    }

    @PostMapping("/{id}/regenerate/stream")
    public SseEmitter regenerate(@AuthenticationPrincipal AuthPrincipal principal,
                                 @PathVariable("id") String messageId,
                                 @RequestHeader("X-Request-Id") String requestId,
                                 @RequestBody(required = false) RegenerateRequest request) {
        String traceId = MDC.get(Result.TRACE_ID_MDC_KEY);
        return chatStreamService.regenerate(principal, messageId, request, requestId, traceId);
    }

    @PatchMapping("/{id}/feedback")
    public Result<FeedbackResultVO> feedback(@AuthenticationPrincipal AuthPrincipal principal,
                                             @PathVariable("id") String messageId,
                                             @Valid @RequestBody FeedbackRequest request) {
        MessageService.FeedbackResult result = messageService.feedback(
                principal.userId(), messageId, request.rating(), request.reason());
        return Result.ok(new FeedbackResultVO(result.messageId(), result.versionId(), result.rating()));
    }

    @GetMapping("/{id}/versions")
    public Result<VersionListVO> versions(@AuthenticationPrincipal AuthPrincipal principal,
                                          @PathVariable("id") String messageId) {
        return Result.ok(new VersionListVO(messageService.listVersions(principal.userId(), messageId)));
    }

    @PutMapping("/{id}/version")
    public Result<MessageVO> switchVersion(@AuthenticationPrincipal AuthPrincipal principal,
                                           @PathVariable("id") String messageId,
                                           @Valid @RequestBody SwitchVersionRequest request) {
        return Result.ok(messageService.switchVersion(principal.userId(), messageId, request.versionId()));
    }
}
