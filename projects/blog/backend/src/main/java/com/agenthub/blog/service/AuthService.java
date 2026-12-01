package com.agenthub.blog.service;

import com.agenthub.blog.common.error.UnauthorizedException;
import com.agenthub.blog.config.BlogJwtVerifier;
import com.agenthub.blog.config.UserContext;
import com.agenthub.blog.dto.AuthTokenView;
import com.agenthub.blog.dto.UserView;
import com.agenthub.blog.entity.BlogUser;
import org.springframework.stereotype.Service;

/**
 * 博客侧认证编排：登录态由 Agent 签发，这里只做转发与本地镜像同步。
 */
@Service
public class AuthService {

    private final AgentAuthClient agentClient;
    private final BlogJwtVerifier jwtVerifier;
    private final BlogTokenService tokenService;
    private final UserService userService;

    public AuthService(AgentAuthClient agentClient,
                       BlogJwtVerifier jwtVerifier,
                       BlogTokenService tokenService,
                       UserService userService) {
        this.agentClient = agentClient;
        this.jwtVerifier = jwtVerifier;
        this.tokenService = tokenService;
        this.userService = userService;
    }

    public String publicKey() {
        return agentClient.publicKey();
    }

    public AuthTokenView login(String account, String password, boolean rememberMe) {
        return toView(agentClient.login(account, password, rememberMe));
    }

    public AuthTokenView verify(String challengeId, String code) {
        return toView(agentClient.verify(challengeId, code));
    }

    public UserView register(String username, String email, String password, String nickname) {
        return syncAndView(agentClient.register(username, email, password, nickname));
    }

    /** 站内续期：验自己的 refresh 令牌 + Redis 一次性白名单，成功后轮换 */
    public AuthTokenView refresh(String refreshToken) {
        BlogJwtVerifier.Principal principal = jwtVerifier.verifyRefresh(refreshToken);
        if (!tokenService.consumeRefresh(jwtVerifier.jti(refreshToken))) {
            throw new UnauthorizedException("登录已过期，请重新登录");
        }
        BlogUser user = userService.find(principal.userId());
        if (user == null) {
            throw new UnauthorizedException("账号不存在，请重新登录");
        }
        BlogTokenService.Issued access = tokenService.accessToken(user);
        BlogTokenService.Issued refresh = tokenService.refreshToken(user);
        tokenService.remember(refresh);
        return new AuthTokenView(access.token(), refresh.token(), tokenService.accessTtlSeconds(),
                UserView.from(user), null, null);
    }

    public UserView me(UserContext context) {
        if (!context.loggedIn()) {
            throw new UnauthorizedException("请先登录");
        }
        BlogUser user = userService.find(context.userId());
        if (user == null) {
            throw new UnauthorizedException("登录状态已失效，请重新登录");
        }
        return UserView.from(user);
    }

    private AuthTokenView toView(AgentAuthClient.LoginData data) {
        if (data.challengeId() != null && !data.challengeId().isBlank()) {
            return new AuthTokenView(null, null, 0, null, data.challengeId(), data.maskedEmail());
        }
        return new AuthTokenView(data.accessToken(), data.refreshToken(), data.expiresIn(),
                syncAndView(data.user()), null, null);
    }

    private UserView syncAndView(AgentAuthClient.AgentUser agentUser) {
        if (agentUser == null || agentUser.id() == null) {
            return null;
        }
        BlogUser user = userService.syncProfile(agentUser.id(), agentUser.username(), agentUser.nickname(),
                agentUser.email(), agentUser.avatarUrl(), agentUser.role());
        return UserView.from(user);
    }
}
