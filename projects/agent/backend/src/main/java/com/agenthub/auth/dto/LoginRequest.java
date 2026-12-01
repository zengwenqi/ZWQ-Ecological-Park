package com.agenthub.auth.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * @param rememberMe  影响 Refresh Token 有效期：true 为 7 天，false 为 1 天
 * @param deviceType 设备类型（web/app），浏览器端缺省为 web；单会话互踢按设备类型分槽位预留
 * @param deviceId   浏览器本地生成的稳定设备标识：登录设备信任风控的锚点，缺省时不发起挑战（兼容未升级客户端）
 */
public record LoginRequest(
        @NotBlank(message = "账号不能为空")
        @Size(max = 128, message = "账号长度不能超过 128")
        String account,

        @NotBlank(message = "密码不能为空")
        @Size(min = 8, max = 8192, message = "密码长度需为 8-64 位（前端 RSA 密文按分段上限放宽）")
        String password,

        Boolean rememberMe,

        @Size(max = 16, message = "设备类型长度不能超过 16")
        String deviceType,

        @Size(max = 64, message = "设备标识长度不能超过 64")
        String deviceId) {
}
