package com.agenthub.blog.controller;

import com.agenthub.blog.common.api.Result;
import com.agenthub.blog.config.RequireLogin;
import com.agenthub.blog.config.UserContext;
import com.agenthub.blog.dto.AuthorArticleView;
import com.agenthub.blog.dto.ProfileView;
import com.agenthub.blog.dto.PublicProfileView;
import com.agenthub.blog.service.ProfileService;
import java.util.List;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 人员档案：个人中心与作者主页共用一套统计口径。
 */
@RestController
@RequestMapping("/blog/v1")
public class ProfileController {

    private final ProfileService profileService;

    public ProfileController(ProfileService profileService) {
        this.profileService = profileService;
    }

    @GetMapping("/me/profile")
    @RequireLogin
    public Result<ProfileView> me(@RequestAttribute(UserContext.ATTRIBUTE) UserContext context) {
        return Result.ok(profileService.me(context.userId()));
    }

    @GetMapping("/users/{id}")
    public Result<PublicProfileView> profile(
            @PathVariable long id,
            @RequestAttribute(value = UserContext.ATTRIBUTE, required = false) UserContext context) {
        return Result.ok(profileService.profile(id, context == null ? null : context.userId()));
    }

    @GetMapping("/users/{id}/articles")
    public Result<List<AuthorArticleView>> articles(
            @PathVariable long id,
            @RequestParam(value = "limit", defaultValue = "20") int limit) {
        return Result.ok(profileService.articles(id, limit));
    }
}
