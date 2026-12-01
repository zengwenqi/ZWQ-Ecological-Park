package com.agenthub.sso.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 首次启动的管理员种子，前缀 {@code sso.admin}。
 *
 * <p>库里已存在同名账号时不会覆盖密码——避免每次重启把线上密码重置回配置值。</p>
 */
@ConfigurationProperties(prefix = "sso.admin")
public record AdminProperties(String username, String password, String email, String nickname, String avatarUrl) {
}
