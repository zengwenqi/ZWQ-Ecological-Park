package com.agenthub.model.controller;

import com.agenthub.common.api.Result;
import com.agenthub.model.dto.SaveModelConfigRequest;
import com.agenthub.model.dto.TransferModelOwnerRequest;
import com.agenthub.model.service.ModelConfigService;
import com.agenthub.model.vo.ModelConfigVO;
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
 * 管理端官方大模型配置，仅 ADMIN 可访问（由 {@code /admin/**} 统一鉴权）。
 *
 * <p>只维护官方配置（所有用户可用），个人配置走 {@link MyModelController}。</p>
 */
@RestController
@RequestMapping("/admin/models")
public class AdminModelController {

    private final ModelConfigService modelConfigService;

    public AdminModelController(ModelConfigService modelConfigService) {
        this.modelConfigService = modelConfigService;
    }

    @GetMapping
    public Result<List<ModelConfigVO>> list() {
        return Result.ok(modelConfigService.listOfficial());
    }

    /** 全部个人配置（含所属用户），供管理员调整归属。 */
    @GetMapping("/personal")
    public Result<List<ModelConfigVO>> listPersonal() {
        return Result.ok(modelConfigService.listAllPersonal());
    }

    /** 官方配置 ↔ 个人配置互转；body 中 ownerId 为空表示转为官方配置。 */
    @PostMapping("/{id}/transfer")
    public Result<ModelConfigVO> transfer(@PathVariable("id") String id,
                                          @RequestBody(required = false) TransferModelOwnerRequest request) {
        return Result.ok(modelConfigService.transfer(id, request == null ? null : request.ownerId()));
    }

    @PostMapping
    public Result<ModelConfigVO> create(@RequestBody SaveModelConfigRequest request) {
        return Result.ok(modelConfigService.createOfficial(request));
    }

    @PutMapping("/{id}")
    public Result<ModelConfigVO> update(@PathVariable("id") String id,
                                        @RequestBody SaveModelConfigRequest request) {
        return Result.ok(modelConfigService.updateOfficial(id, request));
    }

    @DeleteMapping("/{id}")
    public Result<Boolean> delete(@PathVariable("id") String id) {
        modelConfigService.deleteOfficial(id);
        return Result.ok(true);
    }
}
