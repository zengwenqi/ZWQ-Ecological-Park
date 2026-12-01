package com.agenthub.blog.controller;

import com.agenthub.blog.common.api.Result;
import com.agenthub.blog.config.RequireLogin;
import com.agenthub.blog.config.UserContext;
import com.agenthub.blog.dto.AuthLoginRequest;
import com.agenthub.blog.dto.AuthRefreshRequest;
import com.agenthub.blog.dto.AuthRegisterRequest;
import com.agenthub.blog.dto.AuthTokenView;
import com.agenthub.blog.dto.AuthVerifyRequest;
import com.agenthub.blog.dto.UserView;
import com.agenthub.blog.service.AuthService;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 博客侧认证入口：全部转发给 Agent 身份中心，前端只与博客域名通信。
 */
@RestController
@RequestMapping("/blog/v1/auth")
public class AuthController {

    private final AuthService authService;

    public AuthController(AuthService authService) {
        this.authService = authService;
    }

    @GetMapping("/public-key")
    public Result<String> publicKey() {
        return Result.ok(authService.publicKey());
    }

    @PostMapping("/login")
    public Result<AuthTokenView> login(@Valid @RequestBody AuthLoginRequest request) {
        return Result.ok(authService.login(
                request.account(),
                request.password(),
                Boolean.TRUE.equals(request.rememberMe())));
    }

    @PostMapping("/login/verify")
    public Result<AuthTokenView> verify(@Valid @RequestBody AuthVerifyRequest request) {
        return Result.ok(authService.verify(request.challengeId(), request.code()));
    }

    @PostMapping("/register")
    public Result<UserView> register(@Valid @RequestBody AuthRegisterRequest request) {
        return Result.ok(authService.register(
                request.username(),
                request.email(),
                request.password(),
                request.nickname()));
    }

    @PostMapping("/refresh")
    public Result<AuthTokenView> refresh(@Valid @RequestBody AuthRefreshRequest request) {
        return Result.ok(authService.refresh(request.refreshToken()));
    }

    @GetMapping("/me")
    @RequireLogin
    public Result<UserView> me(@RequestAttribute(UserContext.ATTRIBUTE) UserContext context) {
        return Result.ok(authService.me(context));
    }

    @PostMapping("/logout")
    @RequireLogin
    public Result<Void> logout() {
        return Result.ok();
    }
}
