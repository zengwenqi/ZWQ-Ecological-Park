package com.agenthub.blog.controller;

import com.agenthub.blog.common.api.Result;
import com.agenthub.blog.common.web.ClientIp;
import com.agenthub.blog.dto.LikeRequest;
import com.agenthub.blog.dto.LikeState;
import com.agenthub.blog.service.LikeService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 点赞：匿名访客以 X-Visitor-Id 去重；接入身份中心后改为 JWT 中的 user_id。
 */
@RestController
@RequestMapping("/blog/v1/likes")
public class LikeController {

    private final LikeService likeService;

    public LikeController(LikeService likeService) {
        this.likeService = likeService;
    }

    @GetMapping("/stats")
    public Result<LikeState> stats(@RequestParam String targetType,
                                   @RequestParam String targetId,
                                   @RequestHeader(value = "X-Visitor-Id", required = false) String visitorId) {
        return Result.ok(likeService.stats(targetType, targetId, visitorId));
    }

    @PostMapping
    public Result<LikeState> like(@Valid @RequestBody LikeRequest request,
                                  @RequestHeader(value = "X-Visitor-Id", required = false) String visitorId,
                                  HttpServletRequest servletRequest) {
        return Result.ok(likeService.like(request, visitorId, ClientIp.of(servletRequest)));
    }

    @DeleteMapping
    public Result<LikeState> unlike(@RequestParam String targetType,
                                    @RequestParam String targetId,
                                    @RequestHeader(value = "X-Visitor-Id", required = false) String visitorId) {
        return Result.ok(likeService.unlike(targetType, targetId, visitorId));
    }
}
