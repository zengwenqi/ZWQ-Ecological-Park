package com.agenthub.tool.entity;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

/**
 * 单个模板安装参数。
 *
 * @param key          环境变量名或请求头名
 * @param label        界面展示名
 * @param required     安装时是否必填
 * @param secret       是否为敏感值
 * @param target       env 或 header
 * @param defaultValue 默认值，空串表示无默认值
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record TemplateParam(
        String key,
        String label,
        boolean required,
        boolean secret,
        String target,
        String defaultValue) {

    public static final String TARGET_ENV = "env";
    public static final String TARGET_HEADER = "header";

    @JsonIgnore
    public boolean isHeader() {
        return TARGET_HEADER.equalsIgnoreCase(target);
    }
}
