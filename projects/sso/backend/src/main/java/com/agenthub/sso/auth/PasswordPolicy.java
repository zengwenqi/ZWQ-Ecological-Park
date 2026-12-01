package com.agenthub.sso.auth;

import com.agenthub.sso.common.ApiException;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

/**
 * 口令强度校验。规则克制但明确：长度、字母 + 数字、不能与账号相同。
 */
@Component
public class PasswordPolicy {

    private final RegisterProperties properties;

    public PasswordPolicy(RegisterProperties properties) {
        this.properties = properties;
    }

    public void check(String password, String username) {
        int min = properties.passwordMinLength();
        if (!StringUtils.hasText(password) || password.length() < min) {
            throw ApiException.badRequest("密码至少 " + min + " 位");
        }
        if (password.length() > 64) {
            throw ApiException.badRequest("密码不能超过 64 位");
        }
        boolean letter = password.chars().anyMatch(Character::isLetter);
        boolean digit = password.chars().anyMatch(Character::isDigit);
        if (!letter || !digit) {
            throw ApiException.badRequest("密码需要同时包含字母和数字");
        }
        if (StringUtils.hasText(username) && password.equalsIgnoreCase(username.trim())) {
            throw ApiException.badRequest("密码不能与账号相同");
        }
    }
}
