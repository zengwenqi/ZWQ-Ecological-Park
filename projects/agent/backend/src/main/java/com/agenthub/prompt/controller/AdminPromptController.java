package com.agenthub.prompt.controller;

import com.agenthub.auth.security.AuthPrincipal;
import com.agenthub.common.api.Result;
import com.agenthub.prompt.dto.CreatePromptRequest;
import com.agenthub.prompt.dto.CreatePromptVersionRequest;
import com.agenthub.prompt.dto.RollbackPromptRequest;
import com.agenthub.prompt.service.PromptService;
import com.agenthub.prompt.vo.PromptDetailVO;
import com.agenthub.prompt.vo.PromptListVO;
import com.agenthub.prompt.vo.PromptPublishVO;
import com.agenthub.prompt.vo.PromptRollbackVO;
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

/**
 * Prompt 版本管理接口，契约见 05 §12.9；{@code /admin/**} 由安全配置限定管理员。
 */
@RestController
@RequestMapping("/admin/prompts")
public class AdminPromptController {

    private final PromptService promptService;

    public AdminPromptController(PromptService promptService) {
        this.promptService = promptService;
    }

    @GetMapping
    public Result<PromptListVO> list(@AuthenticationPrincipal AuthPrincipal principal) {
        return Result.ok(promptService.list());
    }

    @GetMapping("/{key}")
    public Result<PromptDetailVO> detail(@AuthenticationPrincipal AuthPrincipal principal,
                                         @PathVariable("key") String key) {
        return Result.ok(promptService.detail(key));
    }

    @PostMapping
    public ResponseEntity<Result<PromptDetailVO.PromptVersionVO>> createPrompt(
            @AuthenticationPrincipal AuthPrincipal principal,
            @Valid @RequestBody CreatePromptRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(Result.ok(promptService.createPrompt(principal, request)));
    }

    @PostMapping("/{key}/versions")
    public ResponseEntity<Result<PromptDetailVO.PromptVersionVO>> createVersion(
            @AuthenticationPrincipal AuthPrincipal principal,
            @PathVariable("key") String key,
            @RequestBody(required = false) CreatePromptVersionRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(Result.ok(promptService.createVersion(principal, key, request)));
    }

    @PostMapping("/{key}/versions/{version}/publish")
    public Result<PromptPublishVO> publish(@AuthenticationPrincipal AuthPrincipal principal,
                                           @PathVariable("key") String key,
                                           @PathVariable("version") int version) {
        return Result.ok(promptService.publish(principal, key, version));
    }

    @DeleteMapping("/{key}/versions/{version}")
    public ResponseEntity<Void> deleteVersion(@AuthenticationPrincipal AuthPrincipal principal,
                                              @PathVariable("key") String key,
                                              @PathVariable("version") int version) {
        promptService.deleteVersion(principal, key, version);
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/{key}/versions/{version}/restore")
    public Result<PromptRollbackVO> restore(@AuthenticationPrincipal AuthPrincipal principal,
                                            @PathVariable("key") String key,
                                            @PathVariable("version") int version) {
        return Result.ok(promptService.restore(principal, key, version));
    }

    @PostMapping("/{key}/rollback")
    public Result<PromptRollbackVO> rollback(@AuthenticationPrincipal AuthPrincipal principal,
                                             @PathVariable("key") String key,
                                             @RequestBody(required = false) RollbackPromptRequest request) {
        return Result.ok(promptService.rollback(principal, key, request == null ? null : request.version()));
    }
}
