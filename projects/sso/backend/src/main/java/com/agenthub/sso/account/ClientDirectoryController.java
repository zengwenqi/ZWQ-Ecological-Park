package com.agenthub.sso.account;

import com.agenthub.sso.oidc.ClientRegistry;
import com.agenthub.sso.oidc.SsoGrantService;
import com.agenthub.sso.oidc.SsoSessionService;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 已接入站点清单：首页展示「一次性登录，全站通行」的覆盖面。
 * 只给名称、介绍、首页，不含任何密钥或回调地址。
 */
@RestController
@RequestMapping("/api/clients")
public class ClientDirectoryController {

    private final ClientRegistry clients;
    private final SsoSessionService sessions;
    private final SsoGrantService grants;

    public ClientDirectoryController(ClientRegistry clients,
                                     SsoSessionService sessions,
                                     SsoGrantService grants) {
        this.clients = clients;
        this.sessions = sessions;
        this.grants = grants;
    }

    @GetMapping
    public Map<String, Object> list(HttpServletRequest request) {
        SsoSessionService.Current current = sessions.current(request);
        List<Map<String, Object>> items = new ArrayList<>();
        for (ClientRegistry.Client client : clients.listEnabled()) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("clientId", client.clientId());
            item.put("name", client.name());
            item.put("homepage", client.homepage() == null ? "" : client.homepage());
            item.put("description", client.description() == null ? "" : client.description());
            item.put("covered", current.loggedIn() && grants.exists(current.user().getId(), client.clientId()));
            items.add(item);
        }
        return Map.of("items", items);
    }
}
