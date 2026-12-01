package com.agenthub.sso.oidc;

import org.springframework.stereotype.Service;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 授权流程的公共动作：发码、拼回调、拒绝。
 *
 * <p>authorize 端点与前端确认页都走这里，保证「发码即销毁请求」只有一份实现。</p>
 */
@Service
public class OidcFlowService {

    private final OidcStore store;
    private final SsoGrantService grants;
    private final ClientRegistry clients;

    public OidcFlowService(OidcStore store, SsoGrantService grants, ClientRegistry clients) {
        this.store = store;
        this.grants = grants;
        this.clients = clients;
    }

    /**
     * 生成一次性授权码并清掉待处理请求。
     *
     * <p>管理员授权制站点只刷新已有记录的使用时间；自助确认制站点在用户
     * 首次同意时落一条 granted_by=self 的记录，之后即可静默登录。</p>
     */
    public String issueTicket(String requestId, OidcStore.Pending pending, OidcStore.Sso sso) {
        String code = store.createCode(new OidcStore.Code(
                pending.clientId(), pending.redirectUri(), sso.userId(), sso.username(), sso.role(),
                sso.sid(), sso.deviceType(), sso.rememberMe(), pending.nonce(), pending.scope(),
                pending.codeChallenge(), pending.codeChallengeMethod(), sso.authTime()));
        store.deletePending(requestId);
        ClientRegistry.Client client = clients.find(pending.clientId());
        if (client != null && !client.requireGrant()) {
            grants.selfGrant(sso.userId(), pending.clientId(), pending.scope());
        } else {
            grants.touch(sso.userId(), pending.clientId(), pending.scope());
        }
        return code;
    }

    /** 授权成功后回到接入方，state 原样带回 */
    public String callback(OidcStore.Pending pending, String code) {
        Map<String, String> params = new LinkedHashMap<>();
        params.put("code", code);
        if (pending.state() != null) {
            params.put("state", pending.state());
        }
        return append(pending.redirectUri(), params);
    }

    /** 用户点了拒绝：按 OIDC 规范回 access_denied，而不是留在身份中心 */
    public String denied(OidcStore.Pending pending) {
        Map<String, String> params = new LinkedHashMap<>();
        params.put("error", "access_denied");
        params.put("error_description", "用户取消了授权");
        if (pending.state() != null) {
            params.put("state", pending.state());
        }
        return append(pending.redirectUri(), params);
    }

    public String append(String base, Map<String, String> params) {
        StringBuilder builder = new StringBuilder(base);
        char separator = base.contains("?") ? '&' : '?';
        for (Map.Entry<String, String> entry : params.entrySet()) {
            if (entry.getValue() == null) {
                continue;
            }
            builder.append(separator).append(entry.getKey()).append('=')
                    .append(URLEncoder.encode(entry.getValue(), StandardCharsets.UTF_8));
            separator = '&';
        }
        return builder.toString();
    }
}
