package com.agenthub.blog.controller;

import com.agenthub.blog.common.api.Result;
import com.agenthub.blog.dto.FollowState;
import com.agenthub.blog.dto.FollowView;
import com.agenthub.blog.service.FollowService;
import java.util.List;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 关注与访客脚印：匿名访客以 X-Visitor-Id 归属。
 */
@RestController
@RequestMapping("/blog/v1/follows")
public class FollowController {

    private final FollowService followService;

    public FollowController(FollowService followService) {
        this.followService = followService;
    }

    @GetMapping
    public Result<List<FollowView>> list(@RequestHeader(value = "X-Visitor-Id", required = false) String visitorId) {
        return Result.ok(followService.list(visitorId));
    }

    @PostMapping("/{followeeId}")
    public Result<FollowState> follow(@PathVariable long followeeId,
                                      @RequestHeader(value = "X-Visitor-Id", required = false) String visitorId) {
        return Result.ok(followService.follow(followeeId, visitorId));
    }

    @DeleteMapping("/{followeeId}")
    public Result<FollowState> unfollow(@PathVariable long followeeId,
                                        @RequestHeader(value = "X-Visitor-Id", required = false) String visitorId) {
        return Result.ok(followService.unfollow(followeeId, visitorId));
    }
}
