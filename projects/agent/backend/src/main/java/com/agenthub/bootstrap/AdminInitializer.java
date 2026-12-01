package com.agenthub.bootstrap;

import com.agenthub.auth.service.PasswordPolicy;
import com.agenthub.config.AppProperties;
import com.agenthub.user.service.UserService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;

import java.util.Locale;

/**
 * 首次启动初始化管理员账号。密码优先取环境变量 {@code ADMIN_PASSWORD}，
 * 默认值仅用于本地开发，生产部署必须覆盖。
 */
@Component
public class AdminInitializer implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(AdminInitializer.class);

    private final UserService userService;
    private final AppProperties properties;

    public AdminInitializer(UserService userService, AppProperties properties) {
        this.userService = userService;
        this.properties = properties;
    }

    @Override
    public void run(ApplicationArguments args) {
        if (userService.adminExists()) {
            return;
        }
        AppProperties.Admin admin = properties.admin();
        PasswordPolicy.validate(admin.password());
        userService.createUser(
                admin.username().trim().toLowerCase(Locale.ROOT),
                admin.email().trim().toLowerCase(Locale.ROOT),
                admin.password(),
                admin.nickname(),
                UserService.ROLE_ADMIN);
        log.warn("已初始化管理员账号 [{}]，默认密码仅用于本地开发，请通过 ADMIN_PASSWORD 环境变量覆盖", admin.username());
    }
}
