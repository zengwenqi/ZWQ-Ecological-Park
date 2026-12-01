package com.agenthub.notification.dto;

import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Size;

import java.util.List;

/**
 * 通知批量操作：批量已读或批量删除的 ID 集合。
 */
public record NotificationBatchRequest(
        @NotEmpty(message = "通知 ID 不能为空")
        @Size(max = 100, message = "单次最多处理 100 条通知")
        List<String> ids) {
}
