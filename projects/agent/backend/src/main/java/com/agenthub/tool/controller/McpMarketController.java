package com.agenthub.tool.controller;

import com.agenthub.auth.security.AuthPrincipal;
import com.agenthub.common.api.PageResult;
import com.agenthub.common.api.Result;
import com.agenthub.tool.dto.CreateMcpTemplateRequest;
import com.agenthub.tool.dto.InstallTemplateRequest;
import com.agenthub.tool.dto.PublishTemplateVersionRequest;
import com.agenthub.tool.dto.RateTemplateRequest;
import com.agenthub.tool.dto.ReviewMcpTemplateRequest;
import com.agenthub.tool.dto.UpdateMcpTemplateRequest;
import com.agenthub.tool.service.McpMarketService;
import com.agenthub.tool.vo.McpInstallResultVO;
import com.agenthub.tool.vo.McpTemplateDetailVO;
import com.agenthub.tool.vo.McpTemplateListVO;
import com.agenthub.tool.vo.McpTemplateVO;
import com.agenthub.tool.vo.McpMarketRankingVO;
import com.agenthub.tool.vo.McpRatingVO;
import com.agenthub.tool.vo.McpUpgradeResultVO;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * MCP 服务市场接口，契约见 05 §12.4 T-14~T-23。
 *
 * <p>模板维护与安装/卸载/升级仅管理员可用；列表、详情、评分与排行对已登录用户开放。</p>
 */
@RestController
@RequestMapping("/mcp/market")
public class McpMarketController {

    private final McpMarketService marketService;

    public McpMarketController(McpMarketService marketService) {
        this.marketService = marketService;
    }

    @GetMapping("/templates")
    public Result<McpTemplateListVO> list(@AuthenticationPrincipal AuthPrincipal principal,
                                          @RequestParam(required = false) String keyword,
                                          @RequestParam(required = false) String category) {
        return Result.ok(marketService.list(principal, keyword, category));
    }

    /**
     * 我的提交：当前用户提交的全部模板（含各审核状态），契约 T-27。
     */
    @GetMapping("/my-templates")
    public Result<PageResult<McpTemplateVO>> myTemplates(@AuthenticationPrincipal AuthPrincipal principal,
                                                         @RequestParam(defaultValue = "1") int page,
                                                         @RequestParam(defaultValue = "20") int size) {
        return Result.ok(marketService.myTemplates(principal, page, size));
    }

    @GetMapping("/templates/{id}")
    public Result<McpTemplateDetailVO> detail(@AuthenticationPrincipal AuthPrincipal principal,
                                              @PathVariable("id") String id) {
        return Result.ok(marketService.detail(principal, id));
    }

    @PostMapping("/templates")
    public ResponseEntity<Result<McpTemplateDetailVO>> create(
            @AuthenticationPrincipal AuthPrincipal principal,
            @Valid @RequestBody CreateMcpTemplateRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(Result.ok(marketService.createTemplate(principal, request)));
    }

    @PatchMapping("/templates/{id}")
    public Result<McpTemplateDetailVO> update(@AuthenticationPrincipal AuthPrincipal principal,
                                              @PathVariable("id") String id,
                                              @Valid @RequestBody UpdateMcpTemplateRequest request) {
        return Result.ok(marketService.updateTemplate(principal, id, request));
    }

    @PostMapping("/templates/{id}/versions")
    public Result<McpTemplateDetailVO> publishVersion(@AuthenticationPrincipal AuthPrincipal principal,
                                                      @PathVariable String id,
                                                      @Valid @RequestBody PublishTemplateVersionRequest request) {
        return Result.ok(marketService.publishVersion(principal, id, request));
    }

    /**
     * 审核模板提交（管理员），契约 T-28。
     */
    @PostMapping("/templates/{id}/review")
    public Result<McpTemplateDetailVO> reviewTemplate(@AuthenticationPrincipal AuthPrincipal principal,
                                                      @PathVariable String id,
                                                      @Valid @RequestBody ReviewMcpTemplateRequest request) {
        return Result.ok(marketService.reviewTemplate(principal, id, request));
    }

    @PostMapping("/templates/{id}/install")
    public ResponseEntity<Result<McpInstallResultVO>> install(
            @AuthenticationPrincipal AuthPrincipal principal,
            @PathVariable("id") String id,
            @Valid @RequestBody(required = false) InstallTemplateRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(Result.ok(marketService.install(principal, id, request)));
    }

    @DeleteMapping("/templates/{id}/install")
    public ResponseEntity<Void> uninstall(@AuthenticationPrincipal AuthPrincipal principal,
                                          @PathVariable("id") String id) {
        marketService.uninstall(principal, id);
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/templates/{id}/upgrade")
    public Result<McpUpgradeResultVO> upgrade(@AuthenticationPrincipal AuthPrincipal principal,
                                              @PathVariable("id") String id) {
        return Result.ok(marketService.upgrade(principal, id));
    }

    @PostMapping("/templates/{id}/rating")
    public Result<McpRatingVO> rate(@AuthenticationPrincipal AuthPrincipal principal,
                                    @PathVariable("id") String id,
                                    @Valid @RequestBody RateTemplateRequest request) {
        return Result.ok(marketService.rate(principal, id, request));
    }

    @GetMapping("/ranking")
    public Result<McpMarketRankingVO> ranking(@AuthenticationPrincipal AuthPrincipal principal,
                                              @RequestParam(value = "limit", required = false) Integer limit) {
        return Result.ok(marketService.ranking(principal, limit));
    }
}
