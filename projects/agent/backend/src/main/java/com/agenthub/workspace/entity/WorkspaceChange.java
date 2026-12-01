package com.agenthub.workspace.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import java.time.LocalDateTime;

/**
 * 智能体文件变更审阅记录。表结构见 {@code V32__workspace_change.sql}。
 *
 * <p>同一会话同一路径只保留一条 pending 记录：{@code base_*} 保留首次变更前的内容，
 * {@code current_*} 跟随最新一次写/删，用于前端展示净 diff 并支持按基线还原。</p>
 */
@TableName("workspace_change")
public class WorkspaceChange {

    public static final String OP_CREATE = "create";
    public static final String OP_MODIFY = "modify";
    public static final String OP_DELETE = "delete";

    public static final String STATUS_PENDING = "pending";
    public static final String STATUS_APPROVED = "approved";
    public static final String STATUS_REVERTED = "reverted";

    @TableId(type = IdType.INPUT)
    private String id;

    private String userId;

    private String conversationId;

    private String folderId;

    private String nodeId;

    private String targetPath;

    private String op;

    private String baseContent;

    private String currentContent;

    private String baseHash;

    private String currentHash;

    private Integer additions;

    private Integer deletions;

    private Boolean revertible;

    private String status;

    private String activeKey;

    private LocalDateTime createdAt;

    private LocalDateTime decidedAt;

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

    public String getConversationId() {
        return conversationId;
    }

    public void setConversationId(String conversationId) {
        this.conversationId = conversationId;
    }

    public String getFolderId() {
        return folderId;
    }

    public void setFolderId(String folderId) {
        this.folderId = folderId;
    }

    public String getNodeId() {
        return nodeId;
    }

    public void setNodeId(String nodeId) {
        this.nodeId = nodeId;
    }

    public String getTargetPath() {
        return targetPath;
    }

    public void setTargetPath(String targetPath) {
        this.targetPath = targetPath;
    }

    public String getOp() {
        return op;
    }

    public void setOp(String op) {
        this.op = op;
    }

    public String getBaseContent() {
        return baseContent;
    }

    public void setBaseContent(String baseContent) {
        this.baseContent = baseContent;
    }

    public String getCurrentContent() {
        return currentContent;
    }

    public void setCurrentContent(String currentContent) {
        this.currentContent = currentContent;
    }

    public String getBaseHash() {
        return baseHash;
    }

    public void setBaseHash(String baseHash) {
        this.baseHash = baseHash;
    }

    public String getCurrentHash() {
        return currentHash;
    }

    public void setCurrentHash(String currentHash) {
        this.currentHash = currentHash;
    }

    public Integer getAdditions() {
        return additions;
    }

    public void setAdditions(Integer additions) {
        this.additions = additions;
    }

    public Integer getDeletions() {
        return deletions;
    }

    public void setDeletions(Integer deletions) {
        this.deletions = deletions;
    }

    public Boolean getRevertible() {
        return revertible;
    }

    public void setRevertible(Boolean revertible) {
        this.revertible = revertible;
    }

    public String getStatus() {
        return status;
    }

    public void setStatus(String status) {
        this.status = status;
    }

    public String getActiveKey() {
        return activeKey;
    }

    public void setActiveKey(String activeKey) {
        this.activeKey = activeKey;
    }

    public LocalDateTime getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(LocalDateTime createdAt) {
        this.createdAt = createdAt;
    }

    public LocalDateTime getDecidedAt() {
        return decidedAt;
    }

    public void setDecidedAt(LocalDateTime decidedAt) {
        this.decidedAt = decidedAt;
    }
}
