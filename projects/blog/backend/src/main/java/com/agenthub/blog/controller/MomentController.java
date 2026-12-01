package com.agenthub.blog.controller;

import com.agenthub.blog.common.api.Result;
import com.agenthub.blog.common.web.ClientIp;
import com.agenthub.blog.dto.MomentCreateRequest;
import com.agenthub.blog.dto.MomentPage;
import com.agenthub.blog.dto.MomentView;
import com.agenthub.blog.service.MomentService;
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
 * 动态：朋友圈式短文，匿名访客以 X-Visitor-Id 归属，与评论、点赞保持同一套身份过渡方案。
 */
@RestController
@RequestMapping("/blog/v1/moments")
public class MomentController {

    private final MomentService momentService;

    public MomentController(MomentService momentService) {
        this.momentService = momentService;
    }

    @GetMapping
    public Result<MomentPage> list(@RequestParam(defaultValue = "1") int page,
                                   @RequestParam(defaultValue = "10") int size,
                                   @RequestHeader(value = "X-Visitor-Id", required = false) String visitorId) {
        return Result.ok(momentService.list(page, size, visitorId));
    }

    @GetMapping("/{id}")
    public Result<MomentView> detail(@PathVariable String id,
                                     @RequestHeader(value = "X-Visitor-Id", required = false) String visitorId) {
        return Result.ok(momentService.detail(id, visitorId));
    }

    @PostMapping
    public Result<MomentView> create(@Valid @RequestBody MomentCreateRequest request,
                                     @RequestHeader(value = "X-Visitor-Id", required = false) String visitorId,
                                     HttpServletRequest servletRequest) {
        return Result.ok(momentService.create(request, visitorId, ClientIp.of(servletRequest)));
    }

    @DeleteMapping("/{id}")
    public Result<Void> delete(@PathVariable String id,
                               @RequestHeader(value = "X-Visitor-Id", required = false) String visitorId) {
        momentService.delete(id, visitorId);
        return Result.ok();
    }
}
