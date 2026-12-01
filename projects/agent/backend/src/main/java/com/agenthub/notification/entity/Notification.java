package com.agenthub.notification.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableLogic;
import com.baomidou.mybatisplus.annotation.TableName;

import java.time.LocalDateTime;

/**
 * 站内通知 {@code notification}，DDL 见 05 §4.9。
 *
 * <p>通知由业务事件异步写入，写入失败只记录日志，不影响主流程。</p>
 */
@TableName("notification")
public class Notification {

    public static final String TYPE_QUOTA = "quota";
    public static final String TYPE_SECURITY = "security";
    public static final String TYPE_EVAL = "eval";
    public static final String TYPE_WORKFLOW = "workflow";
    public static final String TYPE_SYSTEM = "system";
    public static final String TYPE_TOOL = "tool";

    public static final String LEVEL_INFO = "info";
    public static final String LEVEL_SUCCESS = "success";
    public static final String LEVEL_WARNING = "warning";
    public static final String LEVEL_ERROR = "error";

    @TableId(type = IdType.INPUT)
    private String id;

    private String userId;

    private String type;

    private String level;

    private String title;

    private String content;

    private String link;

    private Integer readFlag;

    private LocalDateTime readAt;

    private LocalDateTime createdAt;

    @TableLogic
    private Integer deleted;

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

    public String getLevel() {
        return level;
    }

    public void setLevel(String level) {
        this.level = level;
    }

    public String getTitle() {
        return title;
    }

    public void setTitle(String title) {
        this.title = title;
    }

    public String getContent() {
        return content;
    }

    public void setContent(String content) {
        this.content = content;
    }

    public String getLink() {
        return link;
    }

    public void setLink(String link) {
        this.link = link;
    }

    public Integer getReadFlag() {
        return readFlag;
    }

    public void setReadFlag(Integer readFlag) {
        this.readFlag = readFlag;
    }

    public LocalDateTime getReadAt() {
        return readAt;
    }

    public void setReadAt(LocalDateTime readAt) {
        this.readAt = readAt;
    }

    public LocalDateTime getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(LocalDateTime createdAt) {
        this.createdAt = createdAt;
    }

    public Integer getDeleted() {
        return deleted;
    }

    public void setDeleted(Integer deleted) {
        this.deleted = deleted;
    }
}
