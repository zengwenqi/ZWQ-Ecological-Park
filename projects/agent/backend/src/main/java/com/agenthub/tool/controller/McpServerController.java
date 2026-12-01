package com.agenthub.tool.controller;

import com.agenthub.auth.security.AuthPrincipal;
import com.agenthub.common.api.Result;
import com.agenthub.tool.dto.CreateMcpServerRequest;
import com.agenthub.tool.dto.UpdateMcpServerRequest;
import com.agenthub.tool.service.McpServerService;
import com.agenthub.tool.vo.McpServerListVO;
import com.agenthub.tool.vo.McpServerVO;
import com.agenthub.tool.vo.ServerSyncVO;
import com.agenthub.tool.vo.ServerTestVO;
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
import org.springframework.web.bind.annotation.RestController;

/**
 * MCP 服务管理接口，契约见 05 §12.4 T-01~T-07。
 */
@RestController
@RequestMapping("/mcp/servers")
public class McpServerController {

    private final McpServerService serverService;

    public McpServerController(McpServerService serverService) {
        this.serverService = serverService;
    }

    @GetMapping
    public Result<McpServerListVO> list(@AuthenticationPrincipal AuthPrincipal principal) {
        return Result.ok(serverService.list(principal));
    }

    @GetMapping("/{id}")
    public Result<McpServerVO> detail(@AuthenticationPrincipal AuthPrincipal principal,
                                      @PathVariable("id") String id) {
        return Result.ok(serverService.detail(principal, id));
    }

    @PostMapping
    public ResponseEntity<Result<McpServerVO>> create(@AuthenticationPrincipal AuthPrincipal principal,
                                                      @Valid @RequestBody CreateMcpServerRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(Result.ok(serverService.create(principal, request)));
    }

    @PatchMapping("/{id}")
    public Result<McpServerVO> update(@AuthenticationPrincipal AuthPrincipal principal,
                                      @PathVariable("id") String id,
                                      @Valid @RequestBody UpdateMcpServerRequest request) {
        return Result.ok(serverService.update(principal, id, request));
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<Void> delete(@AuthenticationPrincipal AuthPrincipal principal,
                                       @PathVariable("id") String id) {
        serverService.delete(principal, id);
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/{id}/test")
    public Result<ServerTestVO> test(@AuthenticationPrincipal AuthPrincipal principal,
                                     @PathVariable("id") String id) {
        return Result.ok(serverService.test(principal, id));
    }

    @PostMapping("/{id}/sync")
    public Result<ServerSyncVO> sync(@AuthenticationPrincipal AuthPrincipal principal,
                                     @PathVariable("id") String id) {
        return Result.ok(serverService.sync(principal, id));
    }
}
