package com.agenthub.conversation.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableLogic;
import com.baomidou.mybatisplus.annotation.TableName;
import com.baomidou.mybatisplus.extension.handlers.JacksonTypeHandler;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 会话表 {@code conversation}，DDL 见 05 §4.2。
 */
@TableName(value = "conversation", autoResultMap = true)
public class Conversation {

    @TableId(type = IdType.INPUT)
    private String id;

    private String userId;

    private String title;

    /** 标签，逗号分隔，最多 5 个 */
    private String tags;

    private Boolean pinned;

    /** 1 表示已归档 */
    private Integer archived;

    private String summary;

    private String summaryWatermark;

    private Integer messageCount;

    @TableField(typeHandler = JacksonTypeHandler.class)
    private List<String> lastKbIds;

    private String defaultMode;

    /** 会话默认自定义模型标识，空表示沿用模型路由 */
    private String defaultModelId;

    /** 绑定的工作空间目录，空表示不绑定 */
    private String workspaceNodeId;

    private LocalDateTime lastMessageAt;

    private Integer version;

    private LocalDateTime createdAt;

    private LocalDateTime updatedAt;

    @TableLogic
    private Integer deleted;

    private LocalDateTime deletedAt;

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

    public String getTitle() {
        return title;
    }

    public void setTitle(String title) {
        this.title = title;
    }

    public String getTags() {
        return tags;
    }

    public void setTags(String tags) {
        this.tags = tags;
    }

    public Integer getArchived() {
        return archived;
    }

    public void setArchived(Integer archived) {
        this.archived = archived;
    }

    public Boolean getPinned() {
        return pinned;
    }

    public void setPinned(Boolean pinned) {
        this.pinned = pinned;
    }

    public String getSummary() {
        return summary;
    }

    public void setSummary(String summary) {
        this.summary = summary;
    }

    public String getSummaryWatermark() {
        return summaryWatermark;
    }

    public void setSummaryWatermark(String summaryWatermark) {
        this.summaryWatermark = summaryWatermark;
    }

    public Integer getMessageCount() {
        return messageCount;
    }

    public void setMessageCount(Integer messageCount) {
        this.messageCount = messageCount;
    }

    public List<String> getLastKbIds() {
        return lastKbIds;
    }

    public void setLastKbIds(List<String> lastKbIds) {
        this.lastKbIds = lastKbIds;
    }

    public String getDefaultMode() {
        return defaultMode;
    }

    public void setDefaultMode(String defaultMode) {
        this.defaultMode = defaultMode;
    }

    public String getDefaultModelId() {
        return defaultModelId;
    }

    public void setDefaultModelId(String defaultModelId) {
        this.defaultModelId = defaultModelId;
    }

    public String getWorkspaceNodeId() {
        return workspaceNodeId;
    }

    public void setWorkspaceNodeId(String workspaceNodeId) {
        this.workspaceNodeId = workspaceNodeId;
    }

    public LocalDateTime getLastMessageAt() {
        return lastMessageAt;
    }

    public void setLastMessageAt(LocalDateTime lastMessageAt) {
        this.lastMessageAt = lastMessageAt;
    }

    public Integer getVersion() {
        return version;
    }

    public void setVersion(Integer version) {
        this.version = version;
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

    public LocalDateTime getDeletedAt() {
        return deletedAt;
    }

    public void setDeletedAt(LocalDateTime deletedAt) {
        this.deletedAt = deletedAt;
    }
}
