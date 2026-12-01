package com.agenthub.sso.oidc;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import java.time.LocalDateTime;

/**
 * 接入方注册表。配置里声明的客户端会在启动时同步到这里，
 * 之后新增站点只需改配置重启，不涉及代码分支。
 */
@TableName("oidc_client")
public class OidcClient {

    @TableId(type = IdType.INPUT)
    private String clientId;

    /** SHA-256(secret)；公开客户端为空 */
    private String clientSecretHash;

    private String name;

    /** 站点首页，授权页用来展示与跳转 */
    private String homepage;

    /** 一句话介绍 */
    private String description;

    /** 换行分隔，必须精确匹配 */
    private String redirectUris;

    private String postLogoutRedirectUris;

    private String scopes;

    private Integer enabled;

    /** 1 需要管理员授权；0 用户自助确认即可访问该站点 */
    private Integer requireGrant;

    /** 接入审批：pending 待审批、approved 已通过、rejected 已驳回 */
    private String reviewStatus;

    private String reviewNote;

    private LocalDateTime reviewedAt;

    private String reviewedBy;

    private LocalDateTime createdAt;

    public String getReviewStatus() {
        return reviewStatus;
    }

    public void setReviewStatus(String reviewStatus) {
        this.reviewStatus = reviewStatus;
    }

    public String getReviewNote() {
        return reviewNote;
    }

    public void setReviewNote(String reviewNote) {
        this.reviewNote = reviewNote;
    }

    public LocalDateTime getReviewedAt() {
        return reviewedAt;
    }

    public void setReviewedAt(LocalDateTime reviewedAt) {
        this.reviewedAt = reviewedAt;
    }

    public String getReviewedBy() {
        return reviewedBy;
    }

    public void setReviewedBy(String reviewedBy) {
        this.reviewedBy = reviewedBy;
    }

    public String getClientId() {
        return clientId;
    }

    public void setClientId(String clientId) {
        this.clientId = clientId;
    }

    public String getClientSecretHash() {
        return clientSecretHash;
    }

    public void setClientSecretHash(String clientSecretHash) {
        this.clientSecretHash = clientSecretHash;
    }

    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = name;
    }

    public String getHomepage() {
        return homepage;
    }

    public void setHomepage(String homepage) {
        this.homepage = homepage;
    }

    public String getDescription() {
        return description;
    }

    public void setDescription(String description) {
        this.description = description;
    }

    public String getRedirectUris() {
        return redirectUris;
    }

    public void setRedirectUris(String redirectUris) {
        this.redirectUris = redirectUris;
    }

    public String getPostLogoutRedirectUris() {
        return postLogoutRedirectUris;
    }

    public void setPostLogoutRedirectUris(String postLogoutRedirectUris) {
        this.postLogoutRedirectUris = postLogoutRedirectUris;
    }

    public String getScopes() {
        return scopes;
    }

    public void setScopes(String scopes) {
        this.scopes = scopes;
    }

    public Integer getEnabled() {
        return enabled;
    }

    public void setEnabled(Integer enabled) {
        this.enabled = enabled;
    }

    public Integer getRequireGrant() {
        return requireGrant;
    }

    public void setRequireGrant(Integer requireGrant) {
        this.requireGrant = requireGrant;
    }

    public LocalDateTime getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(LocalDateTime createdAt) {
        this.createdAt = createdAt;
    }
}
