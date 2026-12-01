package com.agenthub.blog.controller;

import com.agenthub.blog.common.api.Result;
import com.agenthub.blog.common.web.ClientIp;
import com.agenthub.blog.dto.BarrageCreateRequest;
import com.agenthub.blog.dto.BarrageView;
import com.agenthub.blog.service.BarrageService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import java.util.List;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 弹幕：按时间倒序拉取最近若干条，发表后直接可见；匿名访客以 X-Visitor-Id 归属。
 */
@RestController
@RequestMapping("/blog/v1/barrage")
public class BarrageController {

    private final BarrageService barrageService;

    public BarrageController(BarrageService barrageService) {
        this.barrageService = barrageService;
    }

    @GetMapping
    public Result<List<BarrageView>> recent(@RequestParam(defaultValue = "30") int limit) {
        return Result.ok(barrageService.recent(limit));
    }

    @PostMapping
    public Result<BarrageView> send(@Valid @RequestBody BarrageCreateRequest request,
                                    @RequestHeader(value = "X-Visitor-Id", required = false) String visitorId,
                                    HttpServletRequest servletRequest) {
        return Result.ok(barrageService.send(request, visitorId, ClientIp.of(servletRequest)));
    }
}
