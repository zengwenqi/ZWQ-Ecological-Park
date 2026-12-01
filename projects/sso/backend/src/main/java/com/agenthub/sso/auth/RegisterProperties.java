package com.agenthub.sso.auth;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 自助注册配置，前缀 {@code sso.register}。
 *
 * <p>{@code exposeCode} 只在没有配置 SMTP 的本地环境打开：验证码直接随响应返回，
 * 方便自测；一旦接上邮件服务就应关闭，验证码只发到邮箱。</p>
 */
@ConfigurationProperties(prefix = "sso.register")
public record RegisterProperties(boolean enabled,
                                 boolean exposeCode,
                                 int passwordMinLength) {

    public RegisterProperties {
        passwordMinLength = passwordMinLength <= 0 ? 8 : passwordMinLength;
    }
}
