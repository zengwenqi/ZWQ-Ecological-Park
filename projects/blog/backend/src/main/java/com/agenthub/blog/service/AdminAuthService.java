package com.agenthub.blog.service;

import com.agenthub.blog.config.AgentJwtVerifier;
import com.agenthub.blog.dto.AdminTokenPair;
import org.springframework.stereotype.Service;

/**
 * 站长鉴权：校验本地 JWT，并在 access token 过期时通过 Agent 续期。
 */
@Service
public class AdminAuthService {

    private static final String BEARER_PREFIX = "Bearer ";

    private final AgentJwtVerifier jwtVerifier;
    private final AgentAuthClient agentAuthClient;

    public AdminAuthService(AgentJwtVerifier jwtVerifier, AgentAuthClient agentAuthClient) {
        this.jwtVerifier = jwtVerifier;
        this.agentAuthClient = agentAuthClient;
    }

    public AdminTokenPair refresh(String refreshToken) {
        jwtVerifier.verifyRefresh(refreshToken);
        AgentAuthClient.TokenPair pair = agentAuthClient.refresh(refreshToken.trim());
        AgentJwtVerifier.AdminPrincipal principal =
                jwtVerifier.verifyAccess(BEARER_PREFIX + pair.accessToken());
        return new AdminTokenPair(
                pair.accessToken(),
                pair.refreshToken(),
                pair.expiresIn(),
                principal.username(),
                principal.expiresAt());
    }
}
