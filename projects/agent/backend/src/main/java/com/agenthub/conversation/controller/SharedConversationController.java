package com.agenthub.conversation.controller;

import com.agenthub.common.api.Result;
import com.agenthub.conversation.service.ConversationShareService;
import com.agenthub.conversation.vo.SharedConversationVO;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.util.StringUtils;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 匿名只读分享页接口，契约见 05 §12.23、§12.24；{@code /shared/**} 已在安全配置中放行。
 */
@RestController
@RequestMapping("/shared")
public class SharedConversationController {

    private final ConversationShareService shareService;

    public SharedConversationController(ConversationShareService shareService) {
        this.shareService = shareService;
    }

    /** 访问时记录 IP / UA / 来源，供分享统计使用。 */
    @GetMapping("/{token}")
    public Result<SharedConversationVO> view(@PathVariable("token") String token,
                                             HttpServletRequest request) {
        return Result.ok(shareService.view(token, clientIp(request),
                request.getHeader("User-Agent"), request.getHeader("Referer")));
    }

    /** 反向代理场景优先取 X-Forwarded-For 的首个地址。 */
    private String clientIp(HttpServletRequest request) {
        String forwarded = request.getHeader("X-Forwarded-For");
        if (StringUtils.hasText(forwarded)) {
            return forwarded.split(",")[0].trim();
        }
        String realIp = request.getHeader("X-Real-IP");
        if (StringUtils.hasText(realIp)) {
            return realIp.trim();
        }
        return request.getRemoteAddr();
    }
}
