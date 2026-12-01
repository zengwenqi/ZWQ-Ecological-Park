package com.agenthub.tool.controller;

import com.agenthub.auth.security.AuthPrincipal;
import com.agenthub.common.api.Result;
import com.agenthub.tool.dto.UpdateToolPermissionsRequest;
import com.agenthub.tool.service.ToolAccessService;
import com.agenthub.tool.service.ToolCatalogService;
import com.agenthub.tool.vo.PermissionUpdateVO;
import com.agenthub.tool.vo.ToolPermissionListVO;
import jakarta.validation.Valid;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 工具授权查询与维护，契约见 05 §12.4 T-10、T-11。
 */
@RestController
public class ToolPermissionController {

    private final ToolCatalogService catalogService;
    private final ToolAccessService accessService;

    public ToolPermissionController(ToolCatalogService catalogService, ToolAccessService accessService) {
        this.catalogService = catalogService;
        this.accessService = accessService;
    }

    @GetMapping("/tool-permissions")
    public Result<ToolPermissionListVO> list(@AuthenticationPrincipal AuthPrincipal principal,
                                             @RequestParam String subjectType,
                                             @RequestParam String subjectId) {
        accessService.requireAdmin(principal);
        return Result.ok(catalogService.permissions(subjectType, subjectId));
    }

    @PutMapping("/tool-permissions")
    public Result<PermissionUpdateVO> update(@AuthenticationPrincipal AuthPrincipal principal,
                                             @Valid @RequestBody UpdateToolPermissionsRequest request) {
        return Result.ok(catalogService.updatePermissions(principal, request));
    }
}
