package com.agenthub.notification.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.util.List;

/**
 * 更新通知偏好：一次提交全部类型的开关与免打扰时段，服务端按类型覆盖写入。
 */
public record UpdateNotificationPreferencesRequest(
        @NotEmpty(message = "偏好列表不能为空")
        @Size(max = 10, message = "偏好条目过多")
        @Valid
        List<Item> items) {

    public record Item(
            @NotNull(message = "通知类型不能为空")
            String type,

            @NotNull(message = "开关状态不能为空")
            Boolean inApp,

            /** 是否启用免打扰，缺省 false */
            Boolean dndEnabled,

            /** 免打扰开始时间 HH:mm，东八区 */
            @Size(max = 5, message = "免打扰开始时间格式不合法")
            String dndStart,

            /** 免打扰结束时间 HH:mm，东八区 */
            @Size(max = 5, message = "免打扰结束时间格式不合法")
            String dndEnd) {
    }
}
