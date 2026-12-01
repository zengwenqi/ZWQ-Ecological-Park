package com.agenthub.tool.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableLogic;
import com.baomidou.mybatisplus.annotation.TableName;
import com.baomidou.mybatisplus.extension.handlers.JacksonTypeHandler;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

/**
 * MCP 服务表 {@code mcp_server}，DDL 见 05 §4.4。
 *
 * <p>工具清单是远端服务的投影，缓存在 {@code tools_json}，不单独建表。
 * {@code env/headers} 中敏感值对外一律掩码为 {@code ****}。</p>
 */
@TableName(value = "mcp_server", autoResultMap = true)
public class McpServer {

    public static final String TRANSPORT_STDIO = "stdio";
    public static final String TRANSPORT_HTTP = "http";

    public static final String HEALTHY = "healthy";
    public static final String UNHEALTHY = "unhealthy";
    public static final String UNKNOWN = "unknown";

    public static final String MASK = "****";

    @TableId(type = IdType.INPUT)
    private String id;

    private String name;

    private String slug;

    private String transport;

    private String command;

    @TableField(typeHandler = JacksonTypeHandler.class)
    private List<String> argsJson;

    @TableField(typeHandler = JacksonTypeHandler.class)
    private Map<String, String> envJson;

    private String url;

    @TableField(typeHandler = JacksonTypeHandler.class)
    private Map<String, String> headersJson;

    private Boolean enabled;

    private String healthStatus;

    private LocalDateTime lastCheckAt;

    private Integer timeoutMs;

    @TableField(typeHandler = JacksonTypeHandler.class)
    private ToolCatalog toolsJson;

    /** 来源市场模板，空表示手工注册 */
    private String templateId;

    /** 安装时的模板版本，用于市场展示可升级状态 */
    private String templateVersion;

    private String createdBy;

    private LocalDateTime createdAt;

    private LocalDateTime updatedAt;

    @TableLogic
    private Integer deleted;

    public String getId() {
        return id;
    }

    public void setId(String id) {
        this.id = id;
    }

    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = name;
    }

    public String getSlug() {
        return slug;
    }

    public void setSlug(String slug) {
        this.slug = slug;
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

    public Map<String, String> getEnvJson() {
        return envJson;
    }

    public void setEnvJson(Map<String, String> envJson) {
        this.envJson = envJson;
    }

    public String getUrl() {
        return url;
    }

    public void setUrl(String url) {
        this.url = url;
    }

    public Map<String, String> getHeadersJson() {
        return headersJson;
    }

    public void setHeadersJson(Map<String, String> headersJson) {
        this.headersJson = headersJson;
    }

    public Boolean getEnabled() {
        return enabled;
    }

    public void setEnabled(Boolean enabled) {
        this.enabled = enabled;
    }

    public String getHealthStatus() {
        return healthStatus;
    }

    public void setHealthStatus(String healthStatus) {
        this.healthStatus = healthStatus;
    }

    public LocalDateTime getLastCheckAt() {
        return lastCheckAt;
    }

    public void setLastCheckAt(LocalDateTime lastCheckAt) {
        this.lastCheckAt = lastCheckAt;
    }

    public Integer getTimeoutMs() {
        return timeoutMs;
    }

    public void setTimeoutMs(Integer timeoutMs) {
        this.timeoutMs = timeoutMs;
    }

    public ToolCatalog getToolsJson() {
        return toolsJson;
    }

    public void setToolsJson(ToolCatalog toolsJson) {
        this.toolsJson = toolsJson;
    }

    public String getTemplateId() {
        return templateId;
    }

    public void setTemplateId(String templateId) {
        this.templateId = templateId;
    }

    public String getTemplateVersion() {
        return templateVersion;
    }

    public void setTemplateVersion(String templateVersion) {
        this.templateVersion = templateVersion;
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

    public LocalDateTime getUpdatedAt() {
        return updatedAt;
    }

    public void setUpdatedAt(LocalDateTime updatedAt) {
        this.updatedAt = updatedAt;
    }

    public Integer getDeleted() {
        return deleted;
    }

    public void setDeleted(Integer deleted) {
        this.deleted = deleted;
    }
}
