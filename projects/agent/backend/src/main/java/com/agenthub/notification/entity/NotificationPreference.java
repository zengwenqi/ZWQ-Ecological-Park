package com.agenthub.notification.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import java.time.LocalDateTime;

/**
 * 站内通知偏好，表结构见 V12 迁移；没有记录时按默认开启处理。
 */
@TableName("notification_preference")
public class NotificationPreference {

    @TableId(type = IdType.INPUT)
    private String id;

    private String userId;

    private String type;

    private Integer inApp;

    /** 是否启用免打扰，1 启用 */
    private Integer dndEnabled;

    /** 免打扰开始时间 HH:mm（东八区） */
    private String dndStart;

    /** 免打扰结束时间 HH:mm（东八区） */
    private String dndEnd;

    private LocalDateTime updatedAt;

    public String getId() {
        return id;
    }

    public void setId(String id) {
        this.id = id;
    }

    public String getUserId() {
        return userId;
    }

    public void setUserId(String userId) {
        this.userId = userId;
    }

    public String getType() {
        return type;
    }

    public void setType(String type) {
        this.type = type;
    }

    public Integer getInApp() {
        return inApp;
    }

    public void setInApp(Integer inApp) {
        this.inApp = inApp;
    }

    public Integer getDndEnabled() {
        return dndEnabled;
    }

    public void setDndEnabled(Integer dndEnabled) {
        this.dndEnabled = dndEnabled;
    }

    public String getDndStart() {
        return dndStart;
    }

    public void setDndStart(String dndStart) {
        this.dndStart = dndStart;
    }

    public String getDndEnd() {
        return dndEnd;
    }

    public void setDndEnd(String dndEnd) {
        this.dndEnd = dndEnd;
    }

    public LocalDateTime getUpdatedAt() {
        return updatedAt;
    }

    public void setUpdatedAt(LocalDateTime updatedAt) {
        this.updatedAt = updatedAt;
    }
}
