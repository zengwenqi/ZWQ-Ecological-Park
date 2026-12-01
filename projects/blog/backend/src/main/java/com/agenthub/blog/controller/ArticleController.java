package com.agenthub.blog.controller;

import com.agenthub.blog.common.api.Result;
import com.agenthub.blog.common.error.ForbiddenException;
import com.agenthub.blog.config.RequireLogin;
import com.agenthub.blog.config.UserContext;
import com.agenthub.blog.dto.ArticleDetailView;
import com.agenthub.blog.dto.ArticlePage;
import com.agenthub.blog.dto.ArticleRequest;
import com.agenthub.blog.dto.ArticleSummaryView;
import com.agenthub.blog.service.ArticleService;
import java.util.List;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.beans.factory.annotation.Value;

/**
 * 文章：公开列表 / 详情 / 构建期快照；登录用户投稿与草稿管理。
 */
@RestController
@RequestMapping("/blog/v1")
public class ArticleController {

    private final ArticleService articleService;
    private final String buildToken;

    public ArticleController(ArticleService articleService,
                             @Value("${blog.build.token:}") String buildToken) {
        this.articleService = articleService;
        this.buildToken = buildToken;
    }

    @GetMapping("/articles")
    public Result<ArticlePage> list(
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "10") int size,
            @RequestParam(required = false) String type) {
        return Result.ok(articleService.publicList(page, size, type));
    }

    /** 构建期快照：sync-posts 脚本读取，导出为 Astro content */
    @GetMapping("/articles/internal/snapshot")
    public Result<List<ArticleDetailView>> snapshot(
            @RequestHeader(value = "X-Build-Token", required = false) String token) {
        if (buildToken != null && !buildToken.isBlank() && !buildToken.equals(token)) {
            throw new ForbiddenException("构建令牌无效");
        }
        return Result.ok(articleService.snapshot());
    }

    @GetMapping("/articles/{slug}")
    public Result<ArticleDetailView> detail(@PathVariable String slug) {
        return Result.ok(articleService.publicDetail(slug));
    }

    @GetMapping("/me/articles")
    @RequireLogin
    public Result<List<ArticleSummaryView>> mine(
            @RequestAttribute(UserContext.ATTRIBUTE) UserContext context) {
        return Result.ok(articleService.mine(context.userId()));
    }

    @GetMapping("/me/articles/{id}")
    @RequireLogin
    public Result<ArticleDetailView> mineDetail(
            @PathVariable String id,
            @RequestAttribute(UserContext.ATTRIBUTE) UserContext context) {
        return Result.ok(articleService.mineDetail(context.userId(), id));
    }

    @PostMapping("/me/articles")
    @RequireLogin
    public Result<ArticleDetailView> create(
            @RequestBody(required = false) ArticleRequest request,
            @RequestAttribute(UserContext.ATTRIBUTE) UserContext context) {
        return Result.ok(articleService.create(context.userId(), request));
    }

    @PatchMapping("/me/articles/{id}")
    @RequireLogin
    public Result<ArticleDetailView> update(
            @PathVariable String id,
            @RequestBody(required = false) ArticleRequest request,
            @RequestAttribute(UserContext.ATTRIBUTE) UserContext context) {
        return Result.ok(articleService.update(context.userId(), id, request));
    }

    @DeleteMapping("/me/articles/{id}")
    @RequireLogin
    public Result<Void> delete(
            @PathVariable String id,
            @RequestAttribute(UserContext.ATTRIBUTE) UserContext context) {
        articleService.deleteOwn(context.userId(), id);
        return Result.ok();
    }
}
