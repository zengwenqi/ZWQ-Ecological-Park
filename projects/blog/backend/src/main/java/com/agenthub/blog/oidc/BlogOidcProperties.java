package com.agenthub.blog.oidc;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 统一身份接入配置，前缀 {@code blog.oidc}。
 *
 * <p>博客是标准 RP：只认发现文档、JWKS 与授权码，不假设身份服务的内部结构。
 * 换掉 issuer 即可切到另一套 OIDC，无需改代码。</p>
 */
@ConfigurationProperties(prefix = "blog.oidc")
public record BlogOidcProperties(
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

    public BlogOidcProperties {
        issuer = trim(issuer, "http://localhost:8070");
        clientId = trim(clientId, "agenthub-blog");
        clientSecret = trim(clientSecret, "sso-blog-dev-secret");
        redirectUri = trim(redirectUri, "http://localhost:8090/blog/v1/auth/oidc/callback");
        postLogoutRedirectUri = trim(postLogoutRedirectUri, "http://localhost:4324/");
        frontendBase = trim(frontendBase, "http://localhost:4324");
        scopes = scopes == null || scopes.isBlank() ? "openid profile email" : scopes;
        stateTtl = stateTtl == null ? Duration.ofMinutes(10) : stateTtl;
        ticketTtl = ticketTtl == null ? Duration.ofMinutes(2) : ticketTtl;
    }

    private static String trim(String value, String fallback) {
        String text = value == null || value.isBlank() ? fallback : value.trim();
        return text.replaceAll("/+$", "");
    }
}
