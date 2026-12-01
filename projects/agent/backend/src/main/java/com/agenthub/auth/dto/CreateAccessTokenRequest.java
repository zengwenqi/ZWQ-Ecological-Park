package com.agenthub.auth.dto;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import java.util.List;

/**
 * 创建个人访问令牌：名称为必填，有效期按天计，缺省或 0 表示永不过期。
 *
 * <p>{@code scopes} 缺省为 read + write；只读令牌无法调用写接口。</p>
 */
public record CreateAccessTokenRequest(
        @NotBlank(message = "令牌名称不能为空")
        @Size(max = 64, message = "令牌名称长度不能超过 64")
        String name,

        @Min(value = 0, message = "有效期不能为负数")
        @Max(value = 3650, message = "有效期不能超过 3650 天")
        Integer expiresInDays,

        @Size(max = 2, message = "权限范围最多 2 项")
        List<String> scopes,

        /** IP 白名单，支持单 IP 与 CIDR；为空表示不限制来源 */
        @Size(max = 20, message = "IP 白名单最多 20 项")
        List<String> allowedCidrs,

        /** 每分钟请求上限，0 表示不限，缺省 60 */
        @Min(value = 0, message = "每分钟请求上限不能为负数")
        @Max(value = 6000, message = "每分钟请求上限不能超过 6000")
        Integer rateLimitPerMin) {
}
