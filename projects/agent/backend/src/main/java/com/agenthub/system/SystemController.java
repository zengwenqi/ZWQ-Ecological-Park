package com.agenthub.system;

import com.agenthub.common.api.Result;
import com.agenthub.config.AppProperties;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 无需认证的系统接口，供前端启动探测与登录页展示。
 */
@RestController
@RequestMapping("/system")
public class SystemController {

    private final AppProperties properties;

    public SystemController(AppProperties properties) {
        this.properties = properties;
    }

    @GetMapping("/health")
    public Result<Map<String, Object>> health() {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("status", "up");
        body.put("version", properties.app().version());
        body.put("time", System.currentTimeMillis());
        return Result.ok(body);
    }

    @GetMapping("/config")
    public Result<SystemConfigVO> config() {
        AppProperties.Limits limits = properties.limits();
        SystemConfigVO config = new SystemConfigVO(
                properties.app().name(),
                properties.app().version(),
                properties.auth().selfRegistrationEnabled(),
                "auto",
                limits.dailyTokenQuota(),
                limits.maxUploadMb(),
                limits.allowedFileTypes(),
                limits.memoryDefaultEnabled(),
                properties.links() == null ? null : properties.links().portalUrl(),
                properties.links() == null ? null : properties.links().ssoUrl());
        return Result.ok(config);
    }
}
