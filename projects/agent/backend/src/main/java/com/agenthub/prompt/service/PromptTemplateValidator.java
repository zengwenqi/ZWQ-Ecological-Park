package com.agenthub.prompt.service;

import com.agenthub.common.error.BusinessException;
import com.agenthub.common.error.ErrorCode;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Prompt 模板校验与摘要计算，契约见 05 §12.9 与 §14.7 的 20006。
 *
 * <p>纯静态逻辑，便于单元测试：正文中的每个占位符都必须有变量声明，
 * 否则运行时会注入空值；反过来，声明但正文暂未使用的变量允许保留，
 * 便于后续在正文中启用，不会导致保存失败。</p>
 */
public final class PromptTemplateValidator {

    /** 合法占位符：{{name}}，允许内部空白与字母数字下划线点横线 */
    private static final Pattern PLACEHOLDER = Pattern.compile("\\{\\{\\s*([A-Za-z0-9_.\\-]+)\\s*}}");

    private static final int HASH_LENGTH = 16;

    private PromptTemplateValidator() {
    }

    /**
     * 校验模板内容与变量声明的一致性，非法时抛出 20006。
     *
     * @param content   模板正文，不能为空白
     * @param variables 变量声明，可为空；非空时要求正文占位符均已声明
     */
    public static void validate(String content, Map<String, Object> variables) {
        if (content == null || content.isBlank()) {
            throw invalid("模板内容不能为空");
        }
        Set<String> placeholders = placeholders(content);
        if (variables == null || variables.isEmpty()) {
            return;
        }
        Set<String> declared = new LinkedHashSet<>(variables.keySet());
        for (String name : placeholders) {
            if (!declared.contains(name)) {
                throw invalid("模板中的变量 {{" + name + "}} 未在变量定义中声明，请补上 " + name
                        + " 的定义后重试");
            }
        }
    }

    /**
     * 提取正文中的占位符名，同时校验花括号配对，语法错误抛出 20006。
     */
    public static Set<String> placeholders(String content) {
        Set<String> names = new LinkedHashSet<>();
        if (content == null || content.isEmpty()) {
            return names;
        }
        Matcher matcher = PLACEHOLDER.matcher(content);
        StringBuilder rest = new StringBuilder();
        int last = 0;
        while (matcher.find()) {
            names.add(matcher.group(1));
            rest.append(content, last, matcher.start());
            last = matcher.end();
        }
        rest.append(content.substring(last));
        String remaining = rest.toString();
        if (remaining.contains("{{") || remaining.contains("}}")) {
            throw invalid("模板占位符语法错误，请使用 {{name}} 形式");
        }
        return names;
    }

    /**
     * 模板内容摘要，取 SHA-256 十六进制前 16 位，用于 prompt_key@version#hash 追溯。
     */
    public static String hash(String content) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] bytes = digest.digest((content == null ? "" : content).getBytes(StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder(bytes.length * 2);
            for (byte value : bytes) {
                hex.append(Character.forDigit((value >> 4) & 0xF, 16));
                hex.append(Character.forDigit(value & 0xF, 16));
            }
            return hex.substring(0, HASH_LENGTH);
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("当前运行环境不支持 SHA-256", ex);
        }
    }

    private static BusinessException invalid(String message) {
        return new BusinessException(ErrorCode.PROMPT_TEMPLATE_INVALID, message);
    }
}
