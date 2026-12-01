package com.agenthub.model.controller;

import com.agenthub.auth.security.AuthPrincipal;
import com.agenthub.common.api.Result;
import com.agenthub.model.dto.SaveModelConfigRequest;
import com.agenthub.model.service.ModelConfigService;
import com.agenthub.model.vo.ModelConfigVO;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 个人大模型配置，任意已登录用户可访问，只能读写自己的配置。
 */
@RestController
@RequestMapping("/models/mine")
public class MyModelController {

    private final ModelConfigService modelConfigService;

    public MyModelController(ModelConfigService modelConfigService) {
        this.modelConfigService = modelConfigService;
    }

    @GetMapping
    public Result<List<ModelConfigVO>> list(@AuthenticationPrincipal AuthPrincipal principal) {
        return Result.ok(modelConfigService.listMine(principal.userId()));
    }

    @PostMapping
    public Result<ModelConfigVO> create(@AuthenticationPrincipal AuthPrincipal principal,
                                        @RequestBody SaveModelConfigRequest request) {
        return Result.ok(modelConfigService.createPersonal(principal.userId(), request));
    }

    @PutMapping("/{id}")
    public Result<ModelConfigVO> update(@AuthenticationPrincipal AuthPrincipal principal,
                                        @PathVariable("id") String id,
                                        @RequestBody SaveModelConfigRequest request) {
        return Result.ok(modelConfigService.updatePersonal(principal.userId(), id, request));
    }

    @DeleteMapping("/{id}")
    public Result<Boolean> delete(@AuthenticationPrincipal AuthPrincipal principal,
                                  @PathVariable("id") String id) {
        modelConfigService.deletePersonal(principal.userId(), id);
        return Result.ok(true);
    }
}
