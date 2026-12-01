package com.agenthub.model.controller;

import com.agenthub.auth.security.AuthPrincipal;
import com.agenthub.common.api.Result;
import com.agenthub.model.service.ModelConfigService;
import com.agenthub.model.vo.ModelConfigVO;
import com.agenthub.model.vo.ModelOptionVO;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 对话可用模型列表，任意已登录用户可访问。
 *
 * <p>返回官方配置与当前用户自己的个人配置，互为隔离。</p>
 */
@RestController
@RequestMapping("/models")
public class ModelOptionController {

    private final ModelConfigService modelConfigService;

    public ModelOptionController(ModelConfigService modelConfigService) {
        this.modelConfigService = modelConfigService;
    }

    @GetMapping
    public Result<List<ModelOptionVO>> options(@AuthenticationPrincipal AuthPrincipal principal) {
        return Result.ok(modelConfigService.options(principal.userId()));
    }

    /** 官方配置只读列表，供普通用户查看管理员维护的可用模型。 */
    @GetMapping("/official")
    public Result<List<ModelConfigVO>> official() {
        return Result.ok(modelConfigService.listOfficial());
    }
}
