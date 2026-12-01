package com.agenthub.tool.controller;

import com.agenthub.auth.security.AuthPrincipal;
import com.agenthub.common.api.Result;
import com.agenthub.tool.dto.ToolTestRequest;
import com.agenthub.tool.service.ToolCatalogService;
import com.agenthub.tool.vo.ToolListVO;
import com.agenthub.tool.vo.ToolTestVO;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/**
 * 工具市场与试用，契约见 05 §12.4 T-08、T-09。
 */
@RestController
public class ToolController {

    private final ToolCatalogService catalogService;

    public ToolController(ToolCatalogService catalogService) {
        this.catalogService = catalogService;
    }

    @GetMapping("/tools")
    public Result<ToolListVO> market(@AuthenticationPrincipal AuthPrincipal principal) {
        return Result.ok(catalogService.market(principal));
    }

    @PostMapping("/tools/{toolName}/test")
    public Result<ToolTestVO> test(@AuthenticationPrincipal AuthPrincipal principal,
                                   @PathVariable("toolName") String toolName,
                                   @RequestBody(required = false) ToolTestRequest request) {
        return Result.ok(catalogService.test(principal, toolName, request));
    }
}
