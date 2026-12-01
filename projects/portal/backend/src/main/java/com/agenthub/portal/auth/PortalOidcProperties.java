package com.agenthub.portal.auth;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 门户统一身份配置，前缀 {@code portal.oidc}。
 *
 * <p>门户是标准 OIDC RP：只依赖发现文档、JWKS 与授权码，不保存 SSO 令牌。
 * 换掉 issuer 即可切换到另一套 OIDC。</p>
 */
@ConfigurationProperties(prefix = "portal.oidc")
public record PortalOidcProperties(
        boolean enabled,
        String issuer,
        String clientId,
        String clientSecret,
        String redirectUri,
        String frontendBase,
        String postLogoutRedirectUri,
        String scopes,
        Duration stateTtl,
        Duration sessionTtl) {

    public PortalOidcProperties {
        issuer = trimSlash(issuer, "http://localhost:8070");
        clientId = trimSlash(clientId, "agenthub-portal");
        clientSecret = clientSecret == null ? "" : clientSecret.trim();
        redirectUri = trimSlash(redirectUri, "http://localhost:8100/portal/v1/auth/oidc/callback");
        frontendBase = trimSlash(frontendBase, "http://localhost:4334");
        postLogoutRedirectUri = trailingSlash(postLogoutRedirectUri, "http://localhost:4334/");
        scopes = scopes == null || scopes.isBlank() ? "openid profile email" : scopes.trim();
        stateTtl = stateTtl == null ? Duration.ofMinutes(10) : stateTtl;
        sessionTtl = sessionTtl == null ? Duration.ofDays(7) : sessionTtl;
    }

    private static String trimSlash(String value, String fallback) {
        String text = value == null || value.isBlank() ? fallback : value.trim();
        return text.replaceAll("/+$", "");
    }

    private static String trailingSlash(String value, String fallback) {
        String text = value == null || value.isBlank() ? fallback : value.trim();
        return text.endsWith("/") ? text : text + "/";
    }
}
