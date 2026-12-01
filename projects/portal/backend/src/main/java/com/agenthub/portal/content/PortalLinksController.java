package com.agenthub.portal.content;

import com.agenthub.portal.common.api.Result;
import com.agenthub.portal.config.PortalProperties;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 生态外链：把 Agent / 博客 / 身份中心的公网地址在运行时下发给前端。
 *
 * <p>地址写死在前端包里会导致线上访问时跳到访客本机的 localhost，因此改为后端配置驱动。
 * 生产未配置对应环境变量时返回空串，前端据此隐藏外链。</p>
 */
@RestController
@RequestMapping("/portal/v1")
public class PortalLinksController {

    private final PortalProperties.Links links;

    public PortalLinksController(PortalProperties properties) {
        this.links = properties.links();
    }

    @GetMapping("/links")
    public Result<PortalProperties.Links> links() {
        return Result.ok(links);
    }
}
