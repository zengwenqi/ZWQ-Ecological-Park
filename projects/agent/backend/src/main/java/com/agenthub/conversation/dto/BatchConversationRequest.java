package com.agenthub.conversation.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Size;

import java.util.List;

/**
 * 会话批量操作：archive/unarchive/delete 使用 ids，tag 额外使用 tags。
 */
public record BatchConversationRequest(
        @NotBlank(message = "批量动作不能为空")
        String action,

        @NotEmpty(message = "会话 ID 不能为空")
        @Size(max = 50, message = "单次最多处理 50 个会话")
        List<String> ids,

        @Size(max = 5, message = "标签最多 5 个")
        List<String> tags) {
}
