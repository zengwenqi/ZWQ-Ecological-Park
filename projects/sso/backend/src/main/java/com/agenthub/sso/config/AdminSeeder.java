package com.agenthub.sso.config;

import com.agenthub.sso.user.SsoUser;
import com.agenthub.sso.user.SsoUserService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

/**
 * 首次启动写入管理员账号，保证服务起来就能登录，不必手工造数据。
 */
@Component
public class AdminSeeder implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(AdminSeeder.class);

    private final AdminProperties properties;
    private final SsoUserService userService;

    public AdminSeeder(AdminProperties properties, SsoUserService userService) {
        this.properties = properties;
        this.userService = userService;
    }

    @Override
    public void run(ApplicationArguments args) {
        if (!StringUtils.hasText(properties.username()) || !StringUtils.hasText(properties.password())) {
            return;
        }
        SsoUser existing = userService.findByAccount(properties.username());
        if (existing != null) {
            return;
        }
        SsoUser created = userService.create(
                properties.username(),
                StringUtils.hasText(properties.email()) ? properties.email() : properties.username() + "@agenthub.local",
                properties.password(),
                StringUtils.hasText(properties.nickname()) ? properties.nickname() : properties.username(),
                properties.avatarUrl(),
                "admin");
        log.info("已初始化统一身份管理员 username={} id={}", created.getUsername(), created.getId());
    }
}
