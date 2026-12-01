package com.agenthub.auth.service;

import com.agenthub.common.error.BusinessException;
import com.agenthub.common.error.ErrorCode;

import java.util.regex.Pattern;

/**
 * 密码策略：8-64 位，同时包含字母与数字（契约 §14.2，错误码 10008）。
 */
public final class PasswordPolicy {

    public static final int MIN_LENGTH = 8;
    public static final int MAX_LENGTH = 64;

    private static final Pattern LETTER = Pattern.compile("[A-Za-z]");
    private static final Pattern DIGIT = Pattern.compile("[0-9]");

    private PasswordPolicy() {
    }

    public static void validate(String password) {
        if (password == null || password.length() < MIN_LENGTH || password.length() > MAX_LENGTH) {
            throw new BusinessException(ErrorCode.WEAK_PASSWORD, "密码长度需为 8-64 位");
        }
        if (!LETTER.matcher(password).find() || !DIGIT.matcher(password).find()) {
            throw new BusinessException(ErrorCode.WEAK_PASSWORD, "密码需同时包含字母和数字");
        }
    }
}
