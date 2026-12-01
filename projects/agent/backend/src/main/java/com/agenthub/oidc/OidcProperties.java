package com.agenthub.oidc;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;

/**
 * 统一身份（OIDC）接入配置，前缀 {@code agenthub.oidc}。
 *
 * <p>控制面是标准 RP：只认发现文档、JWKS 与授权码，不依赖身份服务的私有接口。</p>
 */
@ConfigurationProperties(prefix = "agenthub.oidc")
public record OidcProperties(
        boolean enabled,
        String issuer,
        String clientId,
        String clientSecret,
        String redirectUri,
        String postLogoutRedirectUri,
        String frontendBase,
        String scopes,
        Duration stateTtl,
        Duration ticketTtl) {

    public OidcProperties {
        issuer = trim(issuer, "http://localhost:8070");
        clientId = trim(clientId, "agenthub-agent");
        clientSecret = trim(clientSecret, "sso-agent-dev-secret");
        redirectUri = trim(redirectUri, "http://localhost:8080/api/v1/auth/oidc/callback");
        postLogoutRedirectUri = trim(postLogoutRedirectUri, "http://localhost:5173/");
        frontendBase = trim(frontendBase, "http://localhost:5173");
        scopes = scopes == null || scopes.isBlank() ? "openid profile email" : scopes;
        stateTtl = stateTtl == null ? Duration.ofMinutes(10) : stateTtl;
        ticketTtl = ticketTtl == null ? Duration.ofMinutes(2) : ticketTtl;
    }

    private static String trim(String value, String fallback) {
        String text = value == null || value.isBlank() ? fallback : value.trim();
        return text.replaceAll("/+$", "");
    }
}
