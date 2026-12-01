package com.agenthub.tool.controller;

import com.agenthub.auth.security.AuthPrincipal;
import com.agenthub.common.api.PageResult;
import com.agenthub.common.api.Result;
import com.agenthub.tool.service.ToolAccessService;
import com.agenthub.tool.service.ToolCatalogService;
import com.agenthub.tool.vo.ToolCallLogVO;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 工具调用日志查询，契约见 05 §12.4 T-12；仅管理员可见全量。
 */
@RestController
public class ToolCallLogController {

    private final ToolCatalogService catalogService;
    private final ToolAccessService accessService;

    public ToolCallLogController(ToolCatalogService catalogService, ToolAccessService accessService) {
        this.catalogService = catalogService;
        this.accessService = accessService;
    }

    @GetMapping("/tool-call-logs")
    public Result<PageResult<ToolCallLogVO>> list(@AuthenticationPrincipal AuthPrincipal principal,
                                                  @RequestParam(required = false) String userId,
                                                  @RequestParam(required = false) String toolName,
                                                  @RequestParam(required = false) String status,
                                                  @RequestParam(required = false) Long from,
                                                  @RequestParam(required = false) Long to,
                                                  @RequestParam(defaultValue = "1") int page,
                                                  @RequestParam(defaultValue = "20") int size) {
        accessService.requireAdmin(principal);
        return Result.ok(catalogService.listCallLogs(userId, toolName, status, from, to, page, size));
    }

    /**
     * T-08：导出当前筛选条件下的调用日志 CSV，仅管理员可用。
     */
    @GetMapping("/tool-call-logs/export")
    public ResponseEntity<byte[]> export(@AuthenticationPrincipal AuthPrincipal principal,
                                         @RequestParam(required = false) String userId,
                                         @RequestParam(required = false) String toolName,
                                         @RequestParam(required = false) String status,
                                         @RequestParam(required = false) Long from,
                                         @RequestParam(required = false) Long to) {
        accessService.requireAdmin(principal);
        byte[] body = catalogService.exportCallLogs(userId, toolName, status, from, to);
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"tool-call-logs.csv\"")
                .contentType(new MediaType("text", "csv", java.nio.charset.StandardCharsets.UTF_8))
                .body(body);
    }
}
