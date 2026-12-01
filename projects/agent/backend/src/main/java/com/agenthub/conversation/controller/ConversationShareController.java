package com.agenthub.conversation.controller;

import com.agenthub.auth.security.AuthPrincipal;
import com.agenthub.common.api.Result;
import com.agenthub.conversation.dto.CreateConversationShareRequest;
import com.agenthub.conversation.service.ConversationShareService;
import com.agenthub.conversation.vo.ConversationShareVO;
import com.agenthub.conversation.vo.ShareSourceTrendVO;
import com.agenthub.conversation.vo.ShareStatsVO;
import com.agenthub.conversation.vo.ShareViewPageVO;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 会话分享管理接口，契约见 05 §12.23；匿名只读入口见 {@link SharedConversationController}。
 */
@RestController
@RequestMapping("/conversations/{id}/shares")
public class ConversationShareController {

    private final ConversationShareService shareService;

    public ConversationShareController(ConversationShareService shareService) {
        this.shareService = shareService;
    }

    @GetMapping
    public Result<List<ConversationShareVO>> list(@AuthenticationPrincipal AuthPrincipal principal,
                                                  @PathVariable("id") String id) {
        return Result.ok(shareService.list(principal.userId(), id));
    }

    @PostMapping
    public ResponseEntity<Result<ConversationShareVO>> create(
            @AuthenticationPrincipal AuthPrincipal principal,
            @PathVariable("id") String id,
            @RequestBody(required = false) CreateConversationShareRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(Result.ok(shareService.create(principal.userId(), id, request)));
    }

    /** N-1：分享访问统计，days 默认 7，限制 1-30。 */
    @GetMapping("/{shareId}/stats")
    public Result<ShareStatsVO> stats(@AuthenticationPrincipal AuthPrincipal principal,
                                      @PathVariable("id") String id,
                                      @PathVariable("shareId") String shareId,
                                      @RequestParam(defaultValue = "7") int days) {
        return Result.ok(shareService.stats(principal.userId(), id, shareId, days));
    }

    /** P-1：来源访问趋势，days 默认 7，限制 1-30。 */
    @GetMapping("/{shareId}/stats/sources")
    public Result<ShareSourceTrendVO> sourceTrend(@AuthenticationPrincipal AuthPrincipal principal,
                                                  @PathVariable("id") String id,
                                                  @PathVariable("shareId") String shareId,
                                                  @RequestParam(defaultValue = "7") int days) {
        return Result.ok(shareService.sourceTrend(principal.userId(), id, shareId, days));
    }

    /** O-2：分享访问明细分页，page 从 1 开始，size 限制 1-50；source 可选按来源过滤。 */
    @GetMapping("/{shareId}/views")
    public Result<ShareViewPageVO> views(@AuthenticationPrincipal AuthPrincipal principal,
                                         @PathVariable("id") String id,
                                         @PathVariable("shareId") String shareId,
                                         @RequestParam(defaultValue = "1") int page,
                                         @RequestParam(defaultValue = "20") int size,
                                         @RequestParam(required = false) String source) {
        return Result.ok(shareService.views(principal.userId(), id, shareId, page, size, source));
    }
}
