package com.agenthub.tool.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.baomidou.mybatisplus.extension.handlers.JacksonTypeHandler;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 模板版本历史 {@code mcp_template_version}，用于安装与升级时还原配置。
 */
@TableName(value = "mcp_template_version", autoResultMap = true)
public class McpTemplateVersion {

    @TableId(type = IdType.INPUT)
    private String id;

    private String templateId;

    private String version;

    private String transport;

    private String command;

    @TableField(typeHandler = JacksonTypeHandler.class)
    private List<String> argsJson;

    private String url;

    @TableField(typeHandler = JacksonTypeHandler.class)
    private TemplateParams paramsJson;

    private Integer timeoutMs;

    private String changelog;

    private String createdBy;

    private LocalDateTime createdAt;

    public String getId() {
        return id;
    }

    public void setId(String id) {
        this.id = id;
    }

    public String getTemplateId() {
        return templateId;
    }

    public void setTemplateId(String templateId) {
        this.templateId = templateId;
    }

    public String getVersion() {
        return version;
    }

    public void setVersion(String version) {
        this.version = version;
    }

    public String getTransport() {
        return transport;
    }

    public void setTransport(String transport) {
        this.transport = transport;
    }

    public String getCommand() {
        return command;
    }

    public void setCommand(String command) {
        this.command = command;
    }

    public List<String> getArgsJson() {
        return argsJson;
    }

    public void setArgsJson(List<String> argsJson) {
        this.argsJson = argsJson;
    }

    public String getUrl() {
        return url;
    }

    public void setUrl(String url) {
        this.url = url;
    }

    public TemplateParams getParamsJson() {
        return paramsJson;
    }

    public void setParamsJson(TemplateParams paramsJson) {
        this.paramsJson = paramsJson;
    }

    public Integer getTimeoutMs() {
        return timeoutMs;
    }

    public void setTimeoutMs(Integer timeoutMs) {
        this.timeoutMs = timeoutMs;
    }

    public String getChangelog() {
        return changelog;
    }

    public void setChangelog(String changelog) {
        this.changelog = changelog;
    }

    public String getCreatedBy() {
        return createdBy;
    }

    public void setCreatedBy(String createdBy) {
        this.createdBy = createdBy;
    }

    public LocalDateTime getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(LocalDateTime createdAt) {
        this.createdAt = createdAt;
    }
}
