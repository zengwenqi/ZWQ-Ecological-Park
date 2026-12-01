package com.agenthub.user.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableLogic;
import com.baomidou.mybatisplus.annotation.TableName;
import com.baomidou.mybatisplus.extension.handlers.JacksonTypeHandler;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 用户表 {@code user}，DDL 见 05 §4.1。
 *
 * <p>时间字段统一按 UTC 写入：JDBC 连接强制会话时区为 UTC，
 * 因此 {@link LocalDateTime} 与 UTC 瞬时值一一对应。</p>
 */
@TableName(value = "`user`", autoResultMap = true)
public class User {

    @TableId(type = IdType.INPUT)
    private String id;

    private String username;

    private String email;

    private String passwordHash;

    /** 统一身份 sub：为空表示纯本地账号 */
    private String ssoSub;

    /** 统一身份签发方，用于区分不同身份中心 */
    private String ssoIssuer;

    private String nickname;

    private String avatarUrl;

    private String roleId;

    private Integer status;

    private Integer dailyTokenQuota;

    private Boolean memoryEnabled;

    private String defaultMode;

    private String theme;

    @TableField(typeHandler = JacksonTypeHandler.class)
    private List<String> defaultKbIds;

    private LocalDateTime lastLoginAt;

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

    public String getUsername() {
        return username;
    }

    public void setUsername(String username) {
        this.username = username;
    }

    public String getEmail() {
        return email;
    }

    public void setEmail(String email) {
        this.email = email;
    }

    public String getPasswordHash() {
        return passwordHash;
    }

    public void setPasswordHash(String passwordHash) {
        this.passwordHash = passwordHash;
    }

    public String getSsoSub() {
        return ssoSub;
    }

    public void setSsoSub(String ssoSub) {
        this.ssoSub = ssoSub;
    }

    public String getSsoIssuer() {
        return ssoIssuer;
    }

    public void setSsoIssuer(String ssoIssuer) {
        this.ssoIssuer = ssoIssuer;
    }

    public String getNickname() {
        return nickname;
    }

    public void setNickname(String nickname) {
        this.nickname = nickname;
    }

    public String getAvatarUrl() {
        return avatarUrl;
    }

    public void setAvatarUrl(String avatarUrl) {
        this.avatarUrl = avatarUrl;
    }

    public String getRoleId() {
        return roleId;
    }

    public void setRoleId(String roleId) {
        this.roleId = roleId;
    }

    public Integer getStatus() {
        return status;
    }

    public void setStatus(Integer status) {
        this.status = status;
    }

    public Integer getDailyTokenQuota() {
        return dailyTokenQuota;
    }

    public void setDailyTokenQuota(Integer dailyTokenQuota) {
        this.dailyTokenQuota = dailyTokenQuota;
    }

    public Boolean getMemoryEnabled() {
        return memoryEnabled;
    }

    public void setMemoryEnabled(Boolean memoryEnabled) {
        this.memoryEnabled = memoryEnabled;
    }

    public String getDefaultMode() {
        return defaultMode;
    }

    public void setDefaultMode(String defaultMode) {
        this.defaultMode = defaultMode;
    }

    public String getTheme() {
        return theme;
    }

    public void setTheme(String theme) {
        this.theme = theme;
    }

    public List<String> getDefaultKbIds() {
        return defaultKbIds;
    }

    public void setDefaultKbIds(List<String> defaultKbIds) {
        this.defaultKbIds = defaultKbIds;
    }

    public LocalDateTime getLastLoginAt() {
        return lastLoginAt;
    }

    public void setLastLoginAt(LocalDateTime lastLoginAt) {
        this.lastLoginAt = lastLoginAt;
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
