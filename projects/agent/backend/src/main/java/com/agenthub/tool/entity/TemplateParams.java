package com.agenthub.tool.entity;

import java.util.List;

/**
 * 模板安装参数定义，序列化到 {@code mcp_template.params_json}。
 *
 * @param params 参数列表，{@code target} 为 env 或 header
 */
public record TemplateParams(List<TemplateParam> params) {

    public static TemplateParams of(List<TemplateParam> params) {
        return new TemplateParams(params == null ? List.of() : params);
    }

    public List<TemplateParam> safeParams() {
        return params == null ? List.of() : params;
    }
}
