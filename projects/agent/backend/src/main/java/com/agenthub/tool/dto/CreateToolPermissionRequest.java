package com.agenthub.tool.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * 提交工具权限申请，契约见 05 §12.4 POST /tool-permissions/requests。
 */
public record CreateToolPermissionRequest(
        @NotBlank(message = "serverId 不能为空")
        @Size(max = 26, message = "serverId 最长 26 个字符")
        String serverId,

        @NotBlank(message = "toolName 不能为空")
        @Size(max = 96, message = "toolName 最长 96 个字符")
        String toolName,

        @NotBlank(message = "reason 不能为空")
        @Size(max = 500, message = "申请理由最长 500 个字符")
        String reason) {
}
