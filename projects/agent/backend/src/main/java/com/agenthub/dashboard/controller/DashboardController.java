package com.agenthub.dashboard.controller;

import com.agenthub.auth.security.AuthPrincipal;
import com.agenthub.common.api.Result;
import com.agenthub.dashboard.service.DashboardService;
import com.agenthub.dashboard.vo.CostTrendVO;
import com.agenthub.dashboard.vo.DashboardOverviewVO;
import com.agenthub.dashboard.vo.EvalTrendVO;
import com.agenthub.dashboard.vo.ToolUsageVO;
import com.agenthub.dashboard.vo.UsageTrendVO;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.nio.charset.StandardCharsets;

/**
 * 数据看板接口，契约见 05 §12.8。
 */
@RestController
@RequestMapping("/dashboard")
public class DashboardController {

    private final DashboardService dashboardService;

    public DashboardController(DashboardService dashboardService) {
        this.dashboardService = dashboardService;
    }

    @GetMapping("/overview")
    public Result<DashboardOverviewVO> overview(@AuthenticationPrincipal AuthPrincipal principal,
                                                @RequestParam(required = false) Long from,
                                                @RequestParam(required = false) Long to,
                                                @RequestParam(required = false) String scope) {
        return Result.ok(dashboardService.overview(principal, from, to, scope));
    }

    @GetMapping("/usage")
    public Result<UsageTrendVO> usage(@AuthenticationPrincipal AuthPrincipal principal,
                                      @RequestParam(required = false) Long from,
                                      @RequestParam(required = false) Long to,
                                      @RequestParam(required = false) String route,
                                      @RequestParam(required = false) String model,
                                      @RequestParam(defaultValue = "day") String granularity) {
        return Result.ok(dashboardService.usage(principal, from, to, route, model, granularity));
    }

    @GetMapping("/cost")
    public Result<CostTrendVO> cost(@AuthenticationPrincipal AuthPrincipal principal,
                                    @RequestParam(required = false) Long from,
                                    @RequestParam(required = false) Long to,
                                    @RequestParam(required = false) String model,
                                    @RequestParam(required = false) String user) {
        return Result.ok(dashboardService.cost(principal, from, to, model, user));
    }

    @GetMapping("/tools")
    public Result<ToolUsageVO> tools(@AuthenticationPrincipal AuthPrincipal principal,
                                     @RequestParam(required = false) Long from,
                                     @RequestParam(required = false) Long to,
                                     @RequestParam(required = false) String serverId,
                                     @RequestParam(required = false) String toolName) {
        return Result.ok(dashboardService.tools(principal, from, to, serverId, toolName));
    }

    @GetMapping("/eval-trend")
    public Result<EvalTrendVO> evalTrend(@AuthenticationPrincipal AuthPrincipal principal,
                                         @RequestParam(defaultValue = "3") int limit,
                                         @RequestParam(required = false) String datasetId) {
        return Result.ok(dashboardService.evalTrend(principal, limit, datasetId));
    }

    @GetMapping("/export")
    public ResponseEntity<byte[]> export(@AuthenticationPrincipal AuthPrincipal principal,
                                         @RequestParam("type") String type,
                                         @RequestParam(required = false) Long from,
                                         @RequestParam(required = false) Long to) {
        byte[] content = dashboardService.export(principal, type, from, to);
        String filename = "dashboard-" + type.toLowerCase() + ".csv";
        ContentDisposition disposition = ContentDisposition.attachment()
                .filename(filename, StandardCharsets.UTF_8)
                .build();
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, disposition.toString())
                .contentType(MediaType.parseMediaType("text/csv;charset=UTF-8"))
                .body(content);
    }
}
