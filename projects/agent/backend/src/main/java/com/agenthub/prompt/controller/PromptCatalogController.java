package com.agenthub.prompt.controller;

import com.agenthub.common.api.Result;
import com.agenthub.prompt.service.PromptService;
import com.agenthub.prompt.vo.PromptListVO;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 面向普通用户的 Prompt 模板目录，供工作流 LLM 节点选择已启用的模板。
 *
 * <p>仅返回存在启用版本的模板键，避免用户选中不可用模板。</p>
 */
@RestController
@RequestMapping("/prompts")
public class PromptCatalogController {

    private final PromptService promptService;

    public PromptCatalogController(PromptService promptService) {
        this.promptService = promptService;
    }

    @GetMapping
    public Result<PromptListVO> list() {
        return Result.ok(promptService.listAvailable());
    }
}
