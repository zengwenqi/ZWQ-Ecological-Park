package com.agenthub.auth.controller;

import com.agenthub.auth.dto.ForgotPasswordRequest;
import com.agenthub.auth.dto.LoginRequest;
import com.agenthub.auth.dto.LoginResponse;
import com.agenthub.auth.dto.LoginVerifyRequest;
import com.agenthub.auth.dto.LogoutRequest;
import com.agenthub.auth.dto.RefreshRequest;
import com.agenthub.auth.dto.RegisterRequest;
import com.agenthub.auth.dto.ResetPasswordRequest;
import com.agenthub.auth.dto.TokenResponse;
import com.agenthub.auth.security.AuthPrincipal;
import com.agenthub.auth.service.AuthService;
import com.agenthub.auth.service.PasswordResetService;
import com.agenthub.auth.service.TrustedDeviceService;
import com.agenthub.auth.vo.TrustedDeviceVO;
import com.agenthub.common.api.Result;
import com.agenthub.common.crypto.RsaCipher;
import com.agenthub.user.vo.UserVO;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 认证接口，契约见 05 §12.1。路径前缀 {@code /api/v1} 由 context-path 提供。
 */
@RestController
@RequestMapping("/auth")
public class AuthController {

    private final AuthService authService;
    private final PasswordResetService passwordResetService;
    private final TrustedDeviceService trustedDeviceService;
    private final RsaCipher rsaCipher;

    public AuthController(AuthService authService,
                          PasswordResetService passwordResetService,
                          TrustedDeviceService trustedDeviceService,
                          RsaCipher rsaCipher) {
        this.authService = authService;
        this.passwordResetService = passwordResetService;
        this.trustedDeviceService = trustedDeviceService;
        this.rsaCipher = rsaCipher;
    }

    /**
     * 登录：密码校验通过后，若为未信任设备且邮件通道可用，返回 challengeId +
     * 脱敏邮箱而不签发令牌，前端跳转验证码输入；其余情况直接签发令牌。
     */
    @PostMapping("/login")
    public Result<LoginResponse> login(@Valid @RequestBody LoginRequest request, HttpServletRequest httpRequest) {
        return Result.ok(authService.login(request, httpRequest));
    }

    /**
     * 新设备挑战验证：校验邮箱验证码，通过后完成登录（签发令牌并信任设备）。
     */
    @PostMapping("/login/verify")
    public Result<LoginResponse> verifyLogin(@Valid @RequestBody LoginVerifyRequest request) {
        return Result.ok(authService.verifyChallenge(request));
    }

    /**
     * 本人信任设备列表（登录设备管理）。
     */
    @GetMapping("/devices")
    public Result<List<TrustedDeviceVO>> devices(@AuthenticationPrincipal AuthPrincipal principal) {
        return Result.ok(trustedDeviceService.listByUser(principal.userId()));
    }

    /**
     * 撤销单台信任设备：该设备下次登录需重新通过邮箱验证。
     */
    @DeleteMapping("/devices/{id}")
    public Result<Void> revokeDevice(@AuthenticationPrincipal AuthPrincipal principal, @PathVariable String id) {
        trustedDeviceService.revoke(principal.userId(), id);
        return Result.ok();
    }

    /**
     * 撤销全部信任设备（如在公共环境登录后整体重置）。
     */
    @DeleteMapping("/devices")
    public Result<Void> revokeAllDevices(@AuthenticationPrincipal AuthPrincipal principal) {
        trustedDeviceService.revokeAll(principal.userId());
        return Result.ok();
    }

    /**
     * 前端敏感字段传输加密的 RSA 公钥（PEM），公开接口。
     */
    @GetMapping("/public-key")
    public Result<String> publicKey() {
        return Result.ok(rsaCipher.getPublicKeyPem());
    }

    @PostMapping("/refresh")
    public Result<TokenResponse> refresh(@Valid @RequestBody RefreshRequest request) {
        return Result.ok(authService.refresh(request));
    }

    @PostMapping("/logout")
    public ResponseEntity<Void> logout(@AuthenticationPrincipal AuthPrincipal principal,
                                       @RequestBody(required = false) LogoutRequest request) {
        authService.logout(principal, request == null ? null : request.refreshToken());
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/register")
    public ResponseEntity<Result<UserVO>> register(@Valid @RequestBody RegisterRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED).body(Result.ok(authService.register(request)));
    }

    /**
     * 忘记密码：申请重置令牌，无论邮箱是否存在都返回成功。
     */
    @PostMapping("/forgot-password")
    public Result<Void> forgotPassword(@Valid @RequestBody ForgotPasswordRequest request) {
        passwordResetService.request(request.email());
        return Result.ok();
    }

    /**
     * 忘记密码：使用一次性令牌设置新密码。
     */
    @PostMapping("/reset-password")
    public Result<Void> resetPassword(@Valid @RequestBody ResetPasswordRequest request) {
        passwordResetService.confirm(request.token(), request.newPassword());
        return Result.ok();
    }

    @GetMapping("/me")
    public Result<UserVO> me(@AuthenticationPrincipal AuthPrincipal principal) {
        return Result.ok(authService.currentUser(principal.userId()));
    }
}
