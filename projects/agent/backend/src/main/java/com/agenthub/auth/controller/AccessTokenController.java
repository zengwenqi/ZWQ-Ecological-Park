package com.agenthub.auth.controller;

import com.agenthub.auth.dto.CreateAccessTokenRequest;
import com.agenthub.auth.security.AuthPrincipal;
import com.agenthub.auth.service.PersonalAccessTokenService;
import com.agenthub.auth.vo.AccessTokenUsageVO;
import com.agenthub.auth.vo.AccessTokenVO;
import com.agenthub.auth.vo.CreatedAccessTokenVO;
import com.agenthub.common.api.Result;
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
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 个人访问令牌接口，契约见 05 §12.13。
 */
@RestController
@RequestMapping("/auth/tokens")
public class AccessTokenController {

    private final PersonalAccessTokenService tokenService;

    public AccessTokenController(PersonalAccessTokenService tokenService) {
        this.tokenService = tokenService;
    }

    @GetMapping
    public Result<List<AccessTokenVO>> list(@AuthenticationPrincipal AuthPrincipal principal) {
        return Result.ok(tokenService.list(principal.userId()));
    }

    @PostMapping
    public ResponseEntity<Result<CreatedAccessTokenVO>> create(
            @AuthenticationPrincipal AuthPrincipal principal,
            @Valid @RequestBody CreateAccessTokenRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(Result.ok(tokenService.create(principal.userId(), request)));
    }

    @DeleteMapping("/{id}")
    public Result<Void> revoke(@AuthenticationPrincipal AuthPrincipal principal,
                               @PathVariable String id) {
        tokenService.revoke(principal.userId(), id);
        return Result.ok();
    }

    /** 令牌最近的调用记录，limit 缺省 20，最大 100。 */
    @GetMapping("/{id}/usage")
    public Result<List<AccessTokenUsageVO>> usage(@AuthenticationPrincipal AuthPrincipal principal,
                                                  @PathVariable String id,
                                                  @RequestParam(defaultValue = "20") int limit) {
        return Result.ok(tokenService.listUsage(principal.userId(), id, limit));
    }
}
