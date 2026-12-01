package com.agenthub.portal.admin;

import com.agenthub.portal.common.api.Result;
import com.agenthub.portal.content.SiteContent;
import com.agenthub.portal.content.SiteContentService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 后台站点内容：读取与覆盖保存，保存后前台立即生效。
 */
@RestController
@RequestMapping("/portal/v1/admin/site")
public class AdminSiteController {

    private final SiteContentService siteContentService;

    public AdminSiteController(SiteContentService siteContentService) {
        this.siteContentService = siteContentService;
    }

    @GetMapping
    public Result<SiteContent> get() {
        return Result.ok(siteContentService.get());
    }

    @PutMapping
    public Result<SiteContent> save(@RequestBody SiteContent content) {
        return Result.ok(siteContentService.save(content));
    }
}
