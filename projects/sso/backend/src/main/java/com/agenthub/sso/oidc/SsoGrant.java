package com.agenthub.sso.oidc;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import java.time.LocalDateTime;

/**
 * 管理员为用户开通的站点访问授权。
 *
 * <p>授权的唯一来源是管理员在管理台开通（{@code granted_by} 记录操作人），
 * 用户在授权页只能确认进入，不能自行新增授权；撤销记录后用户立即无法
 * 再通过统一登录进入该站点，已签发的令牌仍按自身有效期失效。</p>
 */
@TableName("sso_grant")
public class SsoGrant {

    @TableId(type = IdType.AUTO)
    private Long id;

    private String userId;

    private String clientId;

    private String scopes;

    /** 授权操作人（管理员账号ID，历史数据为 system） */
    private String grantedBy;

    /** 授权备注 */
    private String note;

    private LocalDateTime createdAt;

    private LocalDateTime lastUsedAt;

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public String getUserId() {
        return userId;
    }

    public void setUserId(String userId) {
        this.userId = userId;
    }

    public String getClientId() {
        return clientId;
    }

    public void setClientId(String clientId) {
        this.clientId = clientId;
    }

    public String getScopes() {
        return scopes;
    }

    public void setScopes(String scopes) {
        this.scopes = scopes;
    }

    public String getGrantedBy() {
        return grantedBy;
    }

    public void setGrantedBy(String grantedBy) {
        this.grantedBy = grantedBy;
    }

    public String getNote() {
        return note;
    }

    public void setNote(String note) {
        this.note = note;
    }

    public LocalDateTime getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(LocalDateTime createdAt) {
        this.createdAt = createdAt;
    }

    public LocalDateTime getLastUsedAt() {
        return lastUsedAt;
    }

    public void setLastUsedAt(LocalDateTime lastUsedAt) {
        this.lastUsedAt = lastUsedAt;
    }
}
