package com.agenthub.blog.controller;

import com.agenthub.blog.common.api.Result;
import com.agenthub.blog.config.UserContext;
import com.agenthub.blog.dto.CheckinRequest;
import com.agenthub.blog.dto.CheckinState;
import com.agenthub.blog.service.CheckinService;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 打卡：每天一次，重复提交幂等返回当日状态。
 *
 * <p>身份双轨：登录用户记为 user:{userId}，未登录按浏览器访客标识记，
 * 两个身份互不冲突——同一浏览器匿名打一次、登录后再打一次都算数。</p>
 */
@RestController
@RequestMapping("/blog/v1/checkins")
public class CheckinController {

    private final CheckinService checkinService;

    public CheckinController(CheckinService checkinService) {
        this.checkinService = checkinService;
    }

    @GetMapping
    public Result<CheckinState> stats(@RequestAttribute(value = UserContext.ATTRIBUTE, required = false) UserContext context,
                                      @RequestHeader(value = "X-Visitor-Id", required = false) String visitorId) {
        return Result.ok(checkinService.stats(identityOf(context, visitorId)));
    }

    @PostMapping
    public Result<CheckinState> checkin(@Valid @RequestBody(required = false) CheckinRequest request,
                                        @RequestAttribute(value = UserContext.ATTRIBUTE, required = false) UserContext context,
                                        @RequestHeader(value = "X-Visitor-Id", required = false) String visitorId) {
        String nickname = context != null && context.loggedIn()
                ? context.nickname()
                : (request == null ? null : request.nickname());
        return Result.ok(checkinService.checkin(identityOf(context, visitorId), nickname));
    }

    /** 登录用账号身份，未登录用浏览器访客身份，两者各自独立累计 */
    private String identityOf(UserContext context, String visitorId) {
        if (context != null && context.loggedIn()) {
            return "user:" + context.userId();
        }
        return visitorId;
    }
}
