package com.agenthub.tool.dto;

import com.agenthub.tool.entity.TemplateParam;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.util.List;

/**
 * 发布模板新版本，配置将写入版本历史并同步为模板当前版本。
 */
public record PublishTemplateVersionRequest(
        @NotBlank(message = "版本号不能为空")
        @Size(max = 20, message = "版本号最长 20 个字符")
        String version,

        @NotBlank(message = "transport 不能为空")
        @Pattern(regexp = "stdio|http", message = "transport 仅支持 stdio 或 http")
        String transport,

        @Size(max = 255, message = "启动命令最长 255 个字符")
        String command,

        List<String> args,

        @Size(max = 512, message = "URL 最长 512 个字符")
        String url,

        List<TemplateParam> params,

        Integer timeoutMs,

        @Size(max = 255, message = "变更说明最长 255 个字符")
        String changelog) {
}
