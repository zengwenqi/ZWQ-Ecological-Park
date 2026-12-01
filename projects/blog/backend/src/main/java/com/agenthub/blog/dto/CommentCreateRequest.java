package com.agenthub.blog.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record CommentCreateRequest(
        @NotBlank(message = "targetType 不能为空")
        @Size(max = 16, message = "targetType 过长")
        String targetType,

        @NotBlank(message = "targetId 不能为空")
        @Size(max = 64, message = "targetId 过长")
        String targetId,

        @Size(max = 26, message = "parentId 无效")
        String parentId,

        @Size(max = 20, message = "昵称最多 20 个字符")
        String nickname,

        @Size(max = 120, message = "站点地址最多 120 个字符")
        String website,

        @NotBlank(message = "评论内容不能为空")
        @Size(max = 1000, message = "评论内容最多 1000 个字符")
        String content
) {
}
