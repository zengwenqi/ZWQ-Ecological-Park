package com.agenthub.tool.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.util.List;

/**
 * 整体替换某主体在某服务下的工具授权，契约见 05 §12.4 PUT /tool-permissions。
 */
public record UpdateToolPermissionsRequest(
        @NotBlank(message = "subjectType 不能为空")
        @Pattern(regexp = "role|user", message = "subjectType 仅支持 role 或 user")
        String subjectType,

        @NotBlank(message = "subjectId 不能为空")
        @Size(max = 26, message = "subjectId 最长 26 个字符")
        String subjectId,

        @NotNull(message = "items 不能为空")
        @Valid
        List<Item> items) {

    /**
     * 单条授权；{@code toolName=*} 表示服务下全部工具。
     */
    public record Item(
            @NotBlank(message = "serverId 不能为空")
            @Size(max = 26, message = "serverId 最长 26 个字符")
            String serverId,

            @Size(max = 64, message = "工具名最长 64 个字符")
            String toolName,

            @NotNull(message = "allowed 不能为空")
            Boolean allowed) {
    }
}
