package com.agenthub.system.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import java.time.LocalDateTime;

/**
 * 系统告警外部通道配置 {@code system_alert_setting}，DDL 见 05 §4.15。
 *
 * <p>表内仅一行，主键固定为 {@code default}。</p>
 */
@TableName("system_alert_setting")
public class SystemAlertSetting {

    @TableId(type = IdType.INPUT)
    private String id;

    private Integer enabled;

    private String webhookUrl;

    /** 静默开始时间，HH:mm（东八区） */
    private String quietStart;

    /** 静默结束时间，HH:mm（东八区） */
    private String quietEnd;

    private LocalDateTime updatedAt;

    public String getId() {
        return id;
    }

    public void setId(String id) {
        this.id = id;
    }

    public Integer getEnabled() {
        return enabled;
    }

    public void setEnabled(Integer enabled) {
        this.enabled = enabled;
    }

    public String getWebhookUrl() {
        return webhookUrl;
    }

    public void setWebhookUrl(String webhookUrl) {
        this.webhookUrl = webhookUrl;
    }

    public String getQuietStart() {
        return quietStart;
    }

    public void setQuietStart(String quietStart) {
        this.quietStart = quietStart;
    }

    public String getQuietEnd() {
        return quietEnd;
    }

    public void setQuietEnd(String quietEnd) {
        this.quietEnd = quietEnd;
    }

    public LocalDateTime getUpdatedAt() {
        return updatedAt;
    }

    public void setUpdatedAt(LocalDateTime updatedAt) {
        this.updatedAt = updatedAt;
    }
}
