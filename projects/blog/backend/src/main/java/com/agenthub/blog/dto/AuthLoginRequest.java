package com.agenthub.blog.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * 登录请求：password 必须是 Agent 公钥加密后的 AH1 密文。
 */
public record AuthLoginRequest(
        @NotBlank(message = "请输入账号")
        @Size(max = 128, message = "账号过长")
        String account,

        @NotBlank(message = "请输入密码")
        @Size(max = 2048, message = "密码密文过长")
        String password,

        Boolean rememberMe) {
}
