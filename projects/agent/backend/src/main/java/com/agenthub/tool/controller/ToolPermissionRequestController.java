package com.agenthub.tool.controller;

import com.agenthub.auth.security.AuthPrincipal;
import com.agenthub.common.api.PageResult;
import com.agenthub.common.api.Result;
import com.agenthub.tool.dto.CreateToolPermissionRequest;
import com.agenthub.tool.dto.DecideToolPermissionRequest;
import com.agenthub.tool.service.ToolPermissionRequestService;
import com.agenthub.tool.vo.ToolPermissionRequestVO;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * 工具权限申请与审批，契约见 05 §12.4 T-24~T-26。
 *
 * <p>列表接口管理员看全部、普通用户只看自己的；审批仅管理员。</p>
 */
@RestController
@RequestMapping("/tool-permissions/requests")
public class ToolPermissionRequestController {

    private final ToolPermissionRequestService requestService;

    public ToolPermissionRequestController(ToolPermissionRequestService requestService) {
        this.requestService = requestService;
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public Result<ToolPermissionRequestVO> create(@AuthenticationPrincipal AuthPrincipal principal,
                                                  @Valid @RequestBody CreateToolPermissionRequest request) {
        return Result.ok(requestService.create(principal, request));
    }

    @GetMapping
    public Result<PageResult<ToolPermissionRequestVO>> list(@AuthenticationPrincipal AuthPrincipal principal,
                                                             @RequestParam(required = false) String status,
                                                             @RequestParam(defaultValue = "1") int page,
                                                             @RequestParam(defaultValue = "20") int size) {
        return Result.ok(requestService.list(principal, status, page, size));
    }

    @PostMapping("/{id}/decision")
    public Result<ToolPermissionRequestVO> decide(@AuthenticationPrincipal AuthPrincipal principal,
                                                  @PathVariable String id,
                                                  @Valid @RequestBody DecideToolPermissionRequest request) {
        return Result.ok(requestService.decide(principal, id, request));
    }
}
