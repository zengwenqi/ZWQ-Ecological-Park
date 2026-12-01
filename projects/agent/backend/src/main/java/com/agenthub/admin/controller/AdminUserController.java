package com.agenthub.admin.controller;

import com.agenthub.admin.dto.DeleteUserRequest;
import com.agenthub.admin.dto.ResetPasswordRequest;
import com.agenthub.admin.dto.UpdateUserRequest;
import com.agenthub.admin.service.AdminUserService;
import com.agenthub.auth.security.AuthPrincipal;
import com.agenthub.common.api.PageResult;
import com.agenthub.common.api.Result;
import com.agenthub.user.vo.UserVO;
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
 * 用户管理接口，契约见 05 §12.9；{@code /admin/**} 由安全配置限定管理员。
 */
@RestController
@RequestMapping("/admin/users")
public class AdminUserController {

    private final AdminUserService adminUserService;

    public AdminUserController(AdminUserService adminUserService) {
        this.adminUserService = adminUserService;
    }

    @GetMapping
    public Result<PageResult<UserVO>> list(@AuthenticationPrincipal AuthPrincipal principal,
                                           @RequestParam(required = false) String keyword,
                                           @RequestParam(required = false) Integer status,
                                           @RequestParam(defaultValue = "1") int page,
                                           @RequestParam(defaultValue = "20") int size) {
        return Result.ok(adminUserService.list(keyword, status, page, size));
    }

    @PatchMapping("/{id}")
    public Result<UserVO> update(@AuthenticationPrincipal AuthPrincipal principal,
                                 @PathVariable("id") String id,
                                 @RequestBody UpdateUserRequest request) {
        return Result.ok(adminUserService.update(principal, id,
                request.status(), request.dailyTokenQuota(), request.role()));
    }

    @DeleteMapping("/{id}")
    public Result<Void> delete(@AuthenticationPrincipal AuthPrincipal principal,
                               @PathVariable("id") String id,
                               @RequestBody DeleteUserRequest request) {
        adminUserService.delete(principal, id, request.confirmUsername());
        return Result.ok(null);
    }

    @PostMapping("/{id}/reset-password")
    public Result<Void> resetPassword(@AuthenticationPrincipal AuthPrincipal principal,
                                      @PathVariable("id") String id,
                                      @RequestBody ResetPasswordRequest request) {
        adminUserService.resetPassword(principal, id, request.newPassword());
        return Result.ok(null);
    }
}
