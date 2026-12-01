package com.agenthub.portal.feed;

import com.agenthub.portal.common.api.Result;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 文章索引：门户不托管正文，只聚合博客公开摘要。
 */
@RestController
@RequestMapping("/portal/v1")
public class WritingController {

    private static final int MAX_SIZE = 20;

    private final FeedService feedService;

    public WritingController(FeedService feedService) {
        this.feedService = feedService;
    }

    @GetMapping("/writing")
    public Result<WritingPage> writing(@RequestParam(defaultValue = "1") int page,
                                       @RequestParam(defaultValue = "10") int size) {
        int safePage = Math.max(1, page);
        int safeSize = Math.min(MAX_SIZE, Math.max(1, size));
        return Result.ok(feedService.page(safePage, safeSize));
    }
}
