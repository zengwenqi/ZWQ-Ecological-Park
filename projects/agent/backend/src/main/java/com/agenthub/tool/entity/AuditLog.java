package com.agenthub.tool.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.baomidou.mybatisplus.extension.handlers.JacksonTypeHandler;

import java.time.LocalDateTime;
import java.util.Map;

/**
 * 审计日志 {@code audit_log}，DDL 见 05 §4.4。
 *
 * <p>失败操作同样落库，{@code result=failed}；{@code detail_json} 只记录脱敏后的摘要。</p>
 */
@TableName(value = "audit_log", autoResultMap = true)
public class AuditLog {

    public static final String RESULT_SUCCESS = "success";
    public static final String RESULT_FAILED = "failed";

    public static final String ACTION_TOOL_CALL = "tool.call";
    public static final String ACTION_PERMISSION_UPDATE = "tool.permission.update";
    public static final String ACTION_SERVER_CREATE = "tool.server.create";
    public static final String ACTION_SERVER_UPDATE = "tool.server.update";
    public static final String ACTION_SERVER_DELETE = "tool.server.delete";
    public static final String ACTION_SERVER_TEST = "tool.server.test";
    public static final String ACTION_TEMPLATE_CREATE = "tool.template.create";
    public static final String ACTION_TEMPLATE_UPDATE = "tool.template.update";
    public static final String ACTION_TEMPLATE_PUBLISH = "tool.template.publish";
    public static final String ACTION_TEMPLATE_INSTALL = "tool.template.install";
    public static final String ACTION_TEMPLATE_UNINSTALL = "tool.template.uninstall";
    public static final String ACTION_TEMPLATE_UPGRADE = "tool.template.upgrade";
    public static final String ACTION_TOOL_REQUEST_CREATE = "tool.permission.request.create";
    public static final String ACTION_TOOL_REQUEST_DECIDE = "tool.permission.request.decide";
    public static final String ACTION_TEMPLATE_SUBMIT = "tool.template.submit";
    public static final String ACTION_TEMPLATE_REVIEW = "tool.template.review";
    public static final String ACTION_USER_UPDATE = "admin.user.update";
    public static final String ACTION_USER_DELETE = "admin.user.delete";
    public static final String ACTION_USER_PASSWORD_RESET = "admin.user.reset-password";
    public static final String ACTION_PROMPT_CREATE = "admin.prompt.create";
    public static final String ACTION_PROMPT_PUBLISH = "admin.prompt.publish";
    public static final String ACTION_PROMPT_ROLLBACK = "admin.prompt.rollback";
    public static final String ACTION_PROMPT_DELETE = "admin.prompt.delete";
    public static final String ACTION_DOC_UPLOAD = "doc.upload";
    public static final String ACTION_DOC_DELETE = "doc.delete";
    public static final String ACTION_DOC_RETRY = "doc.retry";
    public static final String ACTION_KB_DELETE = "kb.delete";
    public static final String ACTION_AUTH_LOGIN = "auth.login";
    public static final String ACTION_AUTH_LOGOUT = "auth.logout";

    @TableId(type = IdType.INPUT)
    private String id;

    private String traceId;

    private String userId;

    private String action;

    private String resourceType;

    private String resourceId;

    @TableField(typeHandler = JacksonTypeHandler.class)
    private Map<String, Object> detailJson;

    private String ip;

    private String result;

    private LocalDateTime createdAt;

    public String getId() {
        return id;
    }

    public void setId(String id) {
        this.id = id;
    }

    public String getTraceId() {
        return traceId;
    }

    public void setTraceId(String traceId) {
        this.traceId = traceId;
    }

    public String getUserId() {
        return userId;
    }

    public void setUserId(String userId) {
        this.userId = userId;
    }

    public String getAction() {
        return action;
    }

    public void setAction(String action) {
        this.action = action;
    }

    public String getResourceType() {
        return resourceType;
    }

    public void setResourceType(String resourceType) {
        this.resourceType = resourceType;
    }

    public String getResourceId() {
        return resourceId;
    }

    public void setResourceId(String resourceId) {
        this.resourceId = resourceId;
    }

    public Map<String, Object> getDetailJson() {
        return detailJson;
    }

    public void setDetailJson(Map<String, Object> detailJson) {
        this.detailJson = detailJson;
    }

    public String getIp() {
        return ip;
    }

    public void setIp(String ip) {
        this.ip = ip;
    }

    public String getResult() {
        return result;
    }

    public void setResult(String result) {
        this.result = result;
    }

    public LocalDateTime getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(LocalDateTime createdAt) {
        this.createdAt = createdAt;
    }
}
