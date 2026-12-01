package com.agenthub.blog.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * 站长接口鉴权入口。
 *
 * <p>本地开发若未启动 Agent，可开启 {@code blog.admin.dev-bypass} 跳过 JWT 校验，
 * 方便直接使用管理端；生产环境必须关闭。</p>
 */
@Component
public class AdminGuard {

    private final BlogJwtVerifier jwtVerifier;
    private final boolean devBypass;

    public AdminGuard(BlogJwtVerifier jwtVerifier,
                      @Value("${blog.admin.dev-bypass:false}") boolean devBypass) {
        this.jwtVerifier = jwtVerifier;
        this.devBypass = devBypass;
    }

    public void verify(String authorization) {
        if (devBypass) {
            return;
        }
        jwtVerifier.verifyAccess(authorization);
    }

    public boolean devBypass() {
        return devBypass;
    }
}
