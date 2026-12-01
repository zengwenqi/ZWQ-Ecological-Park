package com.agenthub.blog.controller;

import com.agenthub.blog.common.api.Result;
import com.agenthub.blog.common.web.ClientIp;
import com.agenthub.blog.dto.CommentCreateRequest;
import com.agenthub.blog.dto.CommentPage;
import com.agenthub.blog.dto.CommentView;
import com.agenthub.blog.service.CommentService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 评论：楼中楼，target_type 区分 article / moment；匿名访客以 X-Visitor-Id 归属。
 */
@RestController
@RequestMapping("/blog/v1/comments")
public class CommentController {

    private final CommentService commentService;

    public CommentController(CommentService commentService) {
        this.commentService = commentService;
    }

    @GetMapping
    public Result<CommentPage> list(@RequestParam String targetType,
                                    @RequestParam String targetId,
                                    @RequestParam(defaultValue = "1") int page,
                                    @RequestParam(defaultValue = "10") int size,
                                    @RequestHeader(value = "X-Visitor-Id", required = false) String visitorId) {
        return Result.ok(commentService.list(targetType, targetId, page, size, visitorId));
    }

    @PostMapping
    public Result<CommentView> create(@Valid @RequestBody CommentCreateRequest request,
                                      @RequestHeader(value = "X-Visitor-Id", required = false) String visitorId,
                                      HttpServletRequest servletRequest) {
        String ip = ClientIp.of(servletRequest);
        String ua = servletRequest.getHeader("User-Agent");
        return Result.ok(commentService.create(request, visitorId, ip, ua));
    }

    @DeleteMapping("/{id}")
    public Result<Void> delete(@PathVariable String id,
                               @RequestHeader(value = "X-Visitor-Id", required = false) String visitorId) {
        commentService.delete(id, visitorId);
        return Result.ok();
    }
}
