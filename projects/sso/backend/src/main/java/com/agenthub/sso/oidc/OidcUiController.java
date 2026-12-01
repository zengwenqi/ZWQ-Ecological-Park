package com.agenthub.sso.oidc;

import com.agenthub.sso.auth.UserView;
import com.agenthub.sso.common.ApiException;
import org.springframework.util.StringUtils;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import jakarta.servlet.http.HttpServletRequest;

import java.net.URI;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 授权确认页所需的接口（只服务本站 SPA）。
 *
 * <p>拆分原因：{@code /oidc/*} 是给接入方浏览器跳转的标准端点，
 * 返回重定向或 JSON 令牌；这里的接口只给身份中心自己的页面用，
 * 依赖同源 Cookie 识别会话，不做任何跨域开放。</p>
 */
@RestController
@RequestMapping("/api/oidc")
public class OidcUiController {

    private final OidcStore store;
    private final ClientRegistry clients;
    private final SsoSessionService sessions;
    private final SsoGrantService grants;
    private final OidcFlowService flow;

    public OidcUiController(OidcStore store,
                            ClientRegistry clients,
                            SsoSessionService sessions,
                            SsoGrantService grants,
                            OidcFlowService flow) {
        this.store = store;
        this.clients = clients;
        this.sessions = sessions;
        this.grants = grants;
        this.flow = flow;
    }

    public record ApproveRequest(String requestId) {
    }

    private static final Map<String, String[]> SCOPE_TEXT = Map.of(
            "openid", new String[]{"身份标识", "确认你是同一个人，用于在各站点之间识别账号"},
            "profile", new String[]{"昵称与头像", "展示你在站内的名字和头像"},
            "email", new String[]{"邮箱地址", "用于账号找回与通知"}
    );

    @GetMapping("/pending")
    public Map<String, Object> pending(@RequestParam("request_id") String requestId, HttpServletRequest request) {
        OidcStore.Pending pending = store.findPending(requestId);
        if (pending == null) {
            throw ApiException.notFound("登录请求已过期，请回到应用重新发起");
        }
        ClientRegistry.Client client = clients.find(pending.clientId());
        if (client == null) {
            throw ApiException.notFound("接入方已停用");
        }

        SsoSessionService.Current current = sessions.current(request);

        Map<String, Object> clientView = new LinkedHashMap<>();
        clientView.put("clientId", client.clientId());
        clientView.put("name", client.name());
        clientView.put("homepage", client.homepage() == null ? "" : client.homepage());
        clientView.put("description", client.description() == null ? "" : client.description());
        clientView.put("initial", initial(client.name()));
        clientView.put("host", host(pending.redirectUri()));
        clientView.put("requireGrant", client.requireGrant());

        List<Map<String, Object>> scopes = new ArrayList<>();
        for (String key : pending.scope().split("\\s+")) {
            if (!StringUtils.hasText(key)) {
                continue;
            }
            String[] text = SCOPE_TEXT.get(key);
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("key", key);
            item.put("label", text == null ? key : text[0]);
            item.put("detail", text == null ? "" : text[1]);
            scopes.add(item);
        }

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("requestId", requestId);
        body.put("client", clientView);
        body.put("scopes", scopes);
        body.put("redirectHost", host(pending.redirectUri()));
        body.put("loggedIn", current.loggedIn());
        if (current.loggedIn()) {
            boolean grantRecord = grants.exists(current.user().getId(), client.clientId());
            // 自助站点：登录即允许进入确认页；管理员授权站点：必须有开通记录
            boolean authorized = grantRecord || !client.requireGrant();
            body.put("user", UserView.of(current.user()));
            body.put("authorized", authorized);
            body.put("granted", grantRecord);
            body.put("consented", grantRecord);
        } else {
            body.put("authorized", false);
            body.put("loginHint", pending.loginHint() == null ? "" : pending.loginHint());
        }
        return body;
    }

    @PostMapping("/approve")
    public Map<String, Object> approve(@RequestBody ApproveRequest payload, HttpServletRequest request) {
        OidcStore.Pending pending = pending(payload.requestId());
        SsoSessionService.Current current = sessions.current(request);
        if (!current.loggedIn()) {
            throw ApiException.unauthorized("登录状态已失效，请重新登录");
        }
        ClientRegistry.Client client = clients.find(pending.clientId());
        if (client != null && client.requireGrant()
                && !grants.exists(current.user().getId(), pending.clientId())) {
            throw ApiException.forbidden("管理员尚未授权你访问该应用，请联系管理员开通后再登录");
        }
        String code = flow.issueTicket(payload.requestId(), pending, current.sso());
        return Map.of("redirect", flow.callback(pending, code));
    }

    @PostMapping("/deny")
    public Map<String, Object> deny(@RequestBody ApproveRequest payload) {
        OidcStore.Pending pending = pending(payload.requestId());
        store.deletePending(payload.requestId());
        return Map.of("redirect", flow.denied(pending));
    }

    private OidcStore.Pending pending(String requestId) {
        if (!StringUtils.hasText(requestId)) {
            throw ApiException.badRequest("缺少登录请求参数");
        }
        OidcStore.Pending pending = store.findPending(requestId);
        if (pending == null) {
            throw ApiException.notFound("登录请求已过期，请回到应用重新发起");
        }
        return pending;
    }

    private String initial(String name) {
        if (!StringUtils.hasText(name)) {
            return "A";
        }
        String trimmed = name.trim();
        return trimmed.substring(0, 1).toUpperCase(java.util.Locale.ROOT);
    }

    private String host(String uri) {
        try {
            URI parsed = URI.create(uri);
            int port = parsed.getPort();
            String host = parsed.getHost() == null ? "" : parsed.getHost();
            return port > 0 && port != 80 && port != 443 ? host + ":" + port : host;
        } catch (RuntimeException ex) {
            return "";
        }
    }
}
