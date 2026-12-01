package com.agenthub.search;

import com.agenthub.auth.security.AuthPrincipal;
import com.agenthub.common.api.Result;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 全局搜索接口，契约见 05 §12.13。
 */
@RestController
@RequestMapping("/search")
public class SearchController {

    private final SearchService searchService;

    public SearchController(SearchService searchService) {
        this.searchService = searchService;
    }

    @GetMapping
    public Result<SearchVO> search(@AuthenticationPrincipal AuthPrincipal principal,
                                   @RequestParam(value = "q", required = false) String keyword,
                                   @RequestParam(value = "type", required = false) String type,
                                   @RequestParam(defaultValue = "10") int limit) {
        return Result.ok(searchService.search(principal.userId(), keyword, type, limit));
    }
}
