package com.agenthub.conversation.controller;

import com.agenthub.auth.security.AuthPrincipal;
import com.agenthub.common.api.PageResponse;
import com.agenthub.common.api.Result;
import com.agenthub.conversation.dto.BatchConversationRequest;
import com.agenthub.conversation.dto.CreateConversationRequest;
import com.agenthub.conversation.dto.UpdateConversationRequest;
import com.agenthub.conversation.service.ConversationExportService;
import com.agenthub.conversation.service.ConversationService;
import com.agenthub.conversation.service.MessageService;
import com.agenthub.conversation.vo.ConversationVO;
import com.agenthub.conversation.vo.MessageSearchHitVO;
import com.agenthub.conversation.vo.MessageVO;
import jakarta.validation.Valid;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 会话与历史消息接口，契约见 05 §12.2。
 */
@RestController
@RequestMapping("/conversations")
public class ConversationController {

    private final ConversationService conversationService;
    private final MessageService messageService;
    private final ConversationExportService exportService;

    public ConversationController(ConversationService conversationService,
                                  MessageService messageService,
                                  ConversationExportService exportService) {
        this.conversationService = conversationService;
        this.messageService = messageService;
        this.exportService = exportService;
    }

    @GetMapping
    public Result<PageResponse<ConversationVO>> list(@AuthenticationPrincipal AuthPrincipal principal,
                                                     @RequestParam(required = false) String keyword,
                                                     @RequestParam(required = false) Boolean pinned,
                                                     @RequestParam(required = false) Boolean archived,
                                                     @RequestParam(required = false) String sort,
                                                     @RequestParam(required = false) String tag,
                                                     @RequestParam(required = false) String cursor,
                                                     @RequestParam(defaultValue = "20") int limit) {
        return Result.ok(conversationService.list(
                principal.userId(), keyword, pinned, archived, sort, tag, cursor, limit));
    }

    /** 批量归档、取消归档、打标签或删除会话。 */
    @PostMapping("/batch")
    public Result<Integer> batch(@AuthenticationPrincipal AuthPrincipal principal,
                                 @Valid @RequestBody BatchConversationRequest request) {
        return Result.ok(conversationService.batch(principal.userId(), request));
    }

    @PostMapping
    public ResponseEntity<Result<ConversationVO>> create(@AuthenticationPrincipal AuthPrincipal principal,
                                                         @RequestBody(required = false) CreateConversationRequest request) {
        CreateConversationRequest body = request != null ? request : new CreateConversationRequest(null, null, null, null);
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(Result.ok(conversationService.create(principal.userId(), body)));
    }

    @GetMapping("/{id}")
    public Result<ConversationVO> get(@AuthenticationPrincipal AuthPrincipal principal,
                                      @PathVariable("id") String id) {
        return Result.ok(conversationService.get(principal.userId(), id));
    }

    @PatchMapping("/{id}")
    public Result<ConversationVO> update(@AuthenticationPrincipal AuthPrincipal principal,
                                         @PathVariable("id") String id,
                                         @RequestBody UpdateConversationRequest request) {
        return Result.ok(conversationService.update(principal.userId(), id, request));
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<Void> delete(@AuthenticationPrincipal AuthPrincipal principal,
                                       @PathVariable("id") String id) {
        conversationService.delete(principal.userId(), id);
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/{id}/messages")
    public Result<PageResponse<MessageVO>> messages(@AuthenticationPrincipal AuthPrincipal principal,
                                                    @PathVariable("id") String id,
                                                    @RequestParam(required = false) String cursor,
                                                    @RequestParam(defaultValue = "20") int limit) {
        return Result.ok(messageService.history(principal.userId(), id, cursor, limit));
    }

    /**
     * 会话内消息搜索，返回命中消息的 ID 与上下文片段，供前端定位。
     */
    @GetMapping("/{id}/messages/search")
    public Result<List<MessageSearchHitVO>> searchMessages(
            @AuthenticationPrincipal AuthPrincipal principal,
            @PathVariable("id") String id,
            @RequestParam String q,
            @RequestParam(defaultValue = "20") int limit) {
        return Result.ok(messageService.search(principal.userId(), id, q, limit));
    }

    /**
     * 导出会话，{@code format} 支持 md（默认）与 json。
     */
    @GetMapping("/{id}/export")
    public ResponseEntity<byte[]> export(@AuthenticationPrincipal AuthPrincipal principal,
                                         @PathVariable("id") String id,
                                         @RequestParam(required = false) String format) {
        ConversationExportService.ExportFile file = exportService.export(principal.userId(), id, format);
        ContentDisposition disposition = ContentDisposition.attachment()
                .filename(file.filename(), java.nio.charset.StandardCharsets.UTF_8)
                .build();
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, disposition.toString())
                .contentType(org.springframework.http.MediaType.parseMediaType(file.contentType()))
                .body(file.content());
    }
}
