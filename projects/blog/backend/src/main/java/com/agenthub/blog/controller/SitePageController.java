package com.agenthub.blog.controller;

import com.agenthub.blog.common.api.Result;
import com.agenthub.blog.config.AdminGuard;
import com.agenthub.blog.service.SitePageService;
import java.util.HashMap;
import java.util.Map;
import org.springframework.http.HttpHeaders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 功能页面内容：前台公开读取，管理台登录后维护。
 */
@RestController
@RequestMapping("/blog/v1/pages")
public class SitePageController {

    private final AdminGuard adminGuard;
    private final SitePageService sitePageService;

    public SitePageController(AdminGuard adminGuard, SitePageService sitePageService) {
        this.adminGuard = adminGuard;
        this.sitePageService = sitePageService;
    }

    /** 前台读取页面正文：未维护时 contentMd 为 null，前端回退内置文案 */
    @GetMapping("/{key}")
    public Result<Map<String, Object>> content(@PathVariable String key) {
        if (!sitePageService.supports(key)) {
            return Result.error(404, "页面不存在");
        }
        // Map.of 不接受 null，未维护时 contentMd 为 null，需用 HashMap
        Map<String, Object> data = new HashMap<>();
        data.put("key", key);
        data.put("contentMd", sitePageService.contentOf(key));
        return Result.ok(data);
    }

    /** 管理台保存页面正文：空白内容视为清空，前台回退默认文案 */
    @PutMapping("/{key}/admin")
    public Result<Map<String, Object>> save(
            @PathVariable String key,
            @RequestBody(required = false) Map<String, String> body,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization) {
        adminGuard.verify(authorization);
        if (!sitePageService.supports(key)) {
            return Result.error(404, "页面不存在");
        }
        String content = sitePageService.save(key, body == null ? "" : body.getOrDefault("contentMd", ""));
        Map<String, Object> data = new HashMap<>();
        data.put("key", key);
        data.put("contentMd", content);
        return Result.ok(data);
    }
}
