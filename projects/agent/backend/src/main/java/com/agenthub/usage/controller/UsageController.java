package com.agenthub.usage.controller;

import com.agenthub.auth.security.AuthPrincipal;
import com.agenthub.chat.stream.UsageQuotaService;
import com.agenthub.common.api.Result;
import com.agenthub.usage.vo.QuotaVO;
import com.agenthub.user.entity.User;
import com.agenthub.user.service.UserService;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;
import java.time.ZoneOffset;

/**
 * 个人额度查询，契约见 05 §12.11。
 */
@RestController
@RequestMapping("/usage")
public class UsageController {

    private static final ZoneOffset EAST8 = ZoneOffset.ofHours(8);

    private final UsageQuotaService quotaService;
    private final UserService userService;

    public UsageController(UsageQuotaService quotaService, UserService userService) {
        this.quotaService = quotaService;
        this.userService = userService;
    }

    @GetMapping("/quota")
    public Result<QuotaVO> quota(@AuthenticationPrincipal AuthPrincipal principal) {
        User user = userService.findById(principal.userId());
        int dailyQuota = user == null || user.getDailyTokenQuota() == null ? 0 : user.getDailyTokenQuota();
        long used = quotaService.usedTokens(principal.userId());
        long remaining = dailyQuota <= 0 ? -1 : Math.max(0, dailyQuota - used);
        double ratio = dailyQuota <= 0 ? 0D : Math.min(1D, (double) used / dailyQuota);
        boolean exhausted = dailyQuota > 0 && used >= dailyQuota;
        return Result.ok(new QuotaVO(
                LocalDate.now(EAST8).toString(),
                dailyQuota,
                used,
                remaining,
                Math.round(ratio * 1000D) / 1000D,
                exhausted,
                quotaService.requestCount(principal.userId())));
    }
}
