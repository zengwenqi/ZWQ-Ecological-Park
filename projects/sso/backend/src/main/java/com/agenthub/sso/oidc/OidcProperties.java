package com.agenthub.sso.oidc;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;
import java.util.List;

/**
 * OIDC 提供方配置，前缀 {@code sso.oidc}。
 *
 * <p>只实现「授权码 + PKCE」这一条主链路：不做多租户、组织树与 SAML/LDAP。
 * issuer 是不带末尾斜杠的绝对地址，发现文档固定在
 * {@code {issuer}/.well-known/openid-configuration}。</p>
 */
@ConfigurationProperties(prefix = "sso.oidc")
public record OidcProperties(
        boolean enabled,
        String issuer,
        Duration codeTtl,
        Duration ssoTtl,
        Duration idTokenTtl,
        Duration pendingTtl,
        Duration accessTokenTtl,
        String signingKey,
        List<Client> clients) {

    public OidcProperties {
        issuer = normalize(issuer, "http://localhost:8070");
        codeTtl = codeTtl == null ? Duration.ofSeconds(60) : codeTtl;
        ssoTtl = ssoTtl == null ? Duration.ofHours(8) : ssoTtl;
        idTokenTtl = idTokenTtl == null ? Duration.ofMinutes(5) : idTokenTtl;
        pendingTtl = pendingTtl == null ? Duration.ofMinutes(10) : pendingTtl;
        accessTokenTtl = accessTokenTtl == null ? Duration.ofMinutes(15) : accessTokenTtl;
        clients = clients == null ? List.of() : List.copyOf(clients);
    }

    private static String normalize(String value, String fallback) {
        String text = value == null || value.isBlank() ? fallback : value.trim();
        return text.replaceAll("/+$", "");
    }

    /**
     * 接入方（RP）。
     *
     * @param clientId               客户端标识，如 agenthub-blog
     * @param clientSecret           客户端密钥；为空表示公开客户端，令牌交换不校验密钥
     * @param name                   展示名称，授权页用来提示「继续前往 X」
     * @param homepage               站点首页，授权页展示并可一键前往
     * @param description            一句话介绍，出现在授权确认与「已接入应用」列表
     * @param redirectUris           回调地址白名单，必须精确匹配
     * @param postLogoutRedirectUris 登出后允许跳回的地址白名单
     * @param requireGrant           是否需要管理员额外授权；为空时沿用管理台设置
     */
    public record Client(String clientId,
                         String clientSecret,
                         String name,
                         String homepage,
                         String description,
                         List<String> redirectUris,
                         List<String> postLogoutRedirectUris,
                         Boolean requireGrant) {

        public Client {
            redirectUris = redirectUris == null ? List.of() : List.copyOf(redirectUris);
            postLogoutRedirectUris = postLogoutRedirectUris == null ? List.of() : List.copyOf(postLogoutRedirectUris);
            name = name == null || name.isBlank() ? clientId : name;
        }

        public boolean publicClient() {
            return clientSecret == null || clientSecret.isBlank();
        }
    }
}
