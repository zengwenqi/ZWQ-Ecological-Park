package com.agenthub.sso.oidc;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;

/**
 * 授权记录读写，按接入方策略区分两种来源：
 * <ul>
 *   <li>管理员授权制：只有管理台开通才写入记录，登录时不自动新增；</li>
 *   <li>用户自助确认制：用户本人在授权页点「同意并进入」后写入 granted_by=self 的记录。</li>
 * </ul>
 */
@Service
public class SsoGrantService {

    private final SsoGrantMapper mapper;
    private final ClientRegistry clients;

    public SsoGrantService(SsoGrantMapper mapper, ClientRegistry clients) {
        this.mapper = mapper;
        this.clients = clients;
    }

    /** 账号中心 / 管理台展示用：带上接入方名称与首页 */
    public record GrantView(String clientId,
                            String name,
                            String homepage,
                            String description,
                            String scopes,
                            String grantedBy,
                            String note,
                            LocalDateTime createdAt,
                            LocalDateTime lastUsedAt) {
    }

    /** 是否已获得管理员授权（登录放行的唯一判据） */
    public boolean exists(String userId, String clientId) {
        if (!StringUtils.hasText(userId) || !StringUtils.hasText(clientId)) {
            return false;
        }
        return mapper.selectCount(Wrappers.<SsoGrant>lambdaQuery()
                .eq(SsoGrant::getUserId, userId)
                .eq(SsoGrant::getClientId, clientId)) > 0;
    }

    /**
     * 管理员开通授权：不存在则插入，存在则视为续期（更新范围与备注）。
     *
     * @return true 表示本次是新增授权
     */
    public boolean grant(String userId, String clientId, String scopes, String grantedBy, String note) {
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        SsoGrant existing = find(userId, clientId);
        if (existing == null) {
            SsoGrant row = new SsoGrant();
            row.setUserId(userId);
            row.setClientId(clientId);
            row.setScopes(scopes);
            row.setGrantedBy(StringUtils.hasText(grantedBy) ? grantedBy : "system");
            row.setNote(note);
            row.setCreatedAt(now);
            row.setLastUsedAt(now);
            mapper.insert(row);
            return true;
        }
        existing.setScopes(scopes);
        existing.setGrantedBy(StringUtils.hasText(grantedBy) ? grantedBy : existing.getGrantedBy());
        if (note != null) {
            existing.setNote(note);
        }
        mapper.updateById(existing);
        return false;
    }

    /**
     * 自助确认制下的用户授权：仅在没有记录时新增，绝不覆盖管理员已开通的记录。
     * 记录用于下一次静默登录，也便于管理台区分授权来源。
     */
    public void selfGrant(String userId, String clientId, String scopes) {
        if (find(userId, clientId) != null) {
            touch(userId, clientId, scopes);
            return;
        }
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        SsoGrant row = new SsoGrant();
        row.setUserId(userId);
        row.setClientId(clientId);
        row.setScopes(scopes);
        row.setGrantedBy("self");
        row.setNote("用户在自助确认制站点自行确认");
        row.setCreatedAt(now);
        row.setLastUsedAt(now);
        mapper.insert(row);
    }

    /** 清掉某站点所有「用户自助确认」产生的授权，管理员开通的记录保留 */
    public int clearSelfGrants(String clientId) {
        return mapper.delete(Wrappers.<SsoGrant>lambdaQuery()
                .eq(SsoGrant::getClientId, clientId)
                .eq(SsoGrant::getGrantedBy, "self"));
    }

    /** 登录使用授权时刷新使用时间；授权不存在时不做任何事（不会新增） */
    public void touch(String userId, String clientId, String scopes) {
        SsoGrant existing = find(userId, clientId);
        if (existing == null) {
            return;
        }
        existing.setScopes(scopes);
        existing.setLastUsedAt(LocalDateTime.now(ZoneOffset.UTC));
        mapper.updateById(existing);
    }

    public List<GrantView> list(String userId) {
        List<GrantView> views = new ArrayList<>();
        for (SsoGrant row : mapper.selectList(Wrappers.<SsoGrant>lambdaQuery()
                .eq(SsoGrant::getUserId, userId)
                .orderByDesc(SsoGrant::getLastUsedAt))) {
            ClientRegistry.Client client = clients.find(row.getClientId());
            if (client == null) {
                continue;
            }
            views.add(new GrantView(client.clientId(), client.name(), client.homepage(),
                    client.description(), row.getScopes(), row.getGrantedBy(), row.getNote(),
                    row.getCreatedAt(), row.getLastUsedAt()));
        }
        return views;
    }

    public boolean revoke(String userId, String clientId) {
        return mapper.delete(Wrappers.<SsoGrant>lambdaQuery()
                .eq(SsoGrant::getUserId, userId)
                .eq(SsoGrant::getClientId, clientId)) > 0;
    }

    private SsoGrant find(String userId, String clientId) {
        if (!StringUtils.hasText(userId) || !StringUtils.hasText(clientId)) {
            return null;
        }
        return mapper.selectOne(Wrappers.<SsoGrant>lambdaQuery()
                .eq(SsoGrant::getUserId, userId)
                .eq(SsoGrant::getClientId, clientId)
                .last("limit 1"));
    }
}
