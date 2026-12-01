package com.agenthub.user.controller;

import com.agenthub.auth.security.AuthPrincipal;
import com.agenthub.common.api.Result;
import com.agenthub.user.dto.ChangePasswordRequest;
import com.agenthub.user.dto.UpdatePreferencesRequest;
import com.agenthub.user.dto.UpdateProfileRequest;
import com.agenthub.user.service.UserProfileService;
import com.agenthub.user.vo.PreferencesVO;
import com.agenthub.user.vo.UserVO;
import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 个人资料与偏好接口，契约见 05 §12.1。
 */
@RestController
@RequestMapping("/users/me")
public class UserController {

    private final UserProfileService profileService;

    public UserController(UserProfileService profileService) {
        this.profileService = profileService;
    }

    /**
     * 昵称与头像统一由身份中心（SSO）维护，控制面不再接受本地修改。
     *
     * <p>保留接口路径是为了让旧客户端收到明确提示，而不是 404 造成排查困难。
     * 双写会导致两边资料不一致，进而使 OIDC 登录同步出现冲突。</p>
     */
    @PatchMapping
    public Result<UserVO> update(@AuthenticationPrincipal AuthPrincipal principal,
                                 @Valid @RequestBody UpdateProfileRequest request) {
        throw new com.agenthub.common.error.BusinessException(
                com.agenthub.common.error.ErrorCode.BAD_REQUEST,
                "昵称与头像请在身份中心修改，控制面已禁止本地修改");
    }

    /**
     * 密码统一由身份中心（SSO）维护，控制面不再接受本地修改。
     *
     * <p>保留接口路径是为了让旧客户端收到明确提示，而不是 404 造成排查困难。
     * 修改密码涉及会话撤销，必须由身份中心统一处理才能同步下线其他系统。</p>
     */
    @PutMapping("/password")
    public ResponseEntity<Void> changePassword(@AuthenticationPrincipal AuthPrincipal principal,
                                               @Valid @RequestBody ChangePasswordRequest request) {
        throw new com.agenthub.common.error.BusinessException(
                com.agenthub.common.error.ErrorCode.BAD_REQUEST,
                "密码请在身份中心修改，控制面已禁止本地修改");
    }

    @GetMapping("/preferences")
    public Result<PreferencesVO> preferences(@AuthenticationPrincipal AuthPrincipal principal) {
        return Result.ok(profileService.preferences(principal.userId()));
    }

    @PutMapping("/preferences")
    public Result<PreferencesVO> updatePreferences(@AuthenticationPrincipal AuthPrincipal principal,
                                                   @Valid @RequestBody UpdatePreferencesRequest request) {
        return Result.ok(profileService.updatePreferences(principal.userId(), request));
    }
}
