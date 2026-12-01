package com.agenthub.sso;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;

/**
 * AgentHub 统一身份服务。
 *
 * <p>独立进程、独立数据库：任何业务站点都不再持有密码，
 * 只通过标准 OIDC（授权码 + PKCE）换取 id_token 与用户信息。</p>
 */
@SpringBootApplication
@ConfigurationPropertiesScan
public class SsoApplication {

    public static void main(String[] args) {
        SpringApplication.run(SsoApplication.class, args);
    }
}
