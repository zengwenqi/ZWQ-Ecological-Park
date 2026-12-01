package com.agenthub.portal.content;

import com.agenthub.portal.common.api.Result;
import com.agenthub.portal.media.MediaReferenceResolver;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 站点叙事：Hero、Now、技术栈、时间线、联系方式、关于正文与叙事块。
 *
 * <p>媒体引用在这里解析成可直接渲染的地址；后台接口返回未解析的引用用于编辑。</p>
 */
@RestController
@RequestMapping("/portal/v1")
public class SiteController {

    private final SiteContentService siteContentService;
    private final MediaReferenceResolver mediaResolver;

    public SiteController(SiteContentService siteContentService, MediaReferenceResolver mediaResolver) {
        this.siteContentService = siteContentService;
        this.mediaResolver = mediaResolver;
    }

    @GetMapping("/site")
    public Result<SiteContent> site() {
        return Result.ok(mediaResolver.resolveSite(siteContentService.get()));
    }
}
