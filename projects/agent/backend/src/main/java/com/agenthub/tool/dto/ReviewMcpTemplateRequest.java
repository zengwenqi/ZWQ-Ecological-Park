package com.agenthub.tool.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/**
 * 管理员审核模板提交，契约见 05 §12.4 POST /mcp/market/templates/{id}/review。
 */
public record ReviewMcpTemplateRequest(
        @NotBlank(message = "action 不能为空")
        @Pattern(regexp = "approve|reject", message = "action 仅支持 approve 或 reject")
        String action,

        @Size(max = 500, message = "审核意见最长 500 个字符")
        String comment) {
}
