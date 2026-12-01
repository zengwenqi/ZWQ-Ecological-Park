package com.agenthub.conversation.controller;

import com.agenthub.auth.security.AuthPrincipal;
import com.agenthub.common.api.Result;
import com.agenthub.conversation.service.ConversationShareService;
import com.agenthub.conversation.vo.ConversationShareVO;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 撤销会话分享，契约见 05 §12.23。用 POST 表达撤销以兼容前端统一拦截器。
 */
@RestController
@RequestMapping("/conversation-shares")
public class ConversationShareRevokeController {

    private final ConversationShareService shareService;

    public ConversationShareRevokeController(ConversationShareService shareService) {
        this.shareService = shareService;
    }

    @PostMapping("/{shareId}/revoke")
    public Result<ConversationShareVO> revoke(@AuthenticationPrincipal AuthPrincipal principal,
                                              @PathVariable("shareId") String shareId) {
        return Result.ok(shareService.revoke(principal.userId(), shareId));
    }
}
