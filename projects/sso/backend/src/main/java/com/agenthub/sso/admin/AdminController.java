package com.agenthub.sso.admin;

import com.agenthub.sso.common.ApiException;
import com.agenthub.sso.oidc.SsoSessionService;
import com.agenthub.sso.user.SsoUser;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/**
 * 管理台接口：只有 role=admin 的账号能进。
 *
 * <p>这里刻意不提供「新建用户」——账号来自注册与管理员种子，
 * 管理台负责的是审批、授权与风险处置，不做账号代管。</p>
 */
@RestController
@RequestMapping("/api/admin")
public class AdminController {

    private final AdminService admin;
    private final SsoSessionService sessions;

    public AdminController(AdminService admin, SsoSessionService sessions) {
        this.admin = admin;
        this.sessions = sessions;
    }

    public record UserPatch(String role, Integer status) {
    }

    public record ClientPatch(String reviewStatus,
                              String reviewNote,
                              Boolean enabled,
                              Boolean requireGrant,
                              String name,
                              String description,
                              String homepage,
                              List<String> redirectUris) {
    }

    @GetMapping("/overview")
    public Map<String, Object> overview(HttpServletRequest request) {
        requireAdmin(request);
        return admin.overview();
    }

    @GetMapping("/users")
    public Map<String, Object> users(@RequestParam(value = "keyword", required = false) String keyword,
                                     HttpServletRequest request) {
        requireAdmin(request);
        return Map.of("items", admin.users(keyword));
    }

    @PatchMapping("/users/{id}")
    public Map<String, Object> updateUser(@PathVariable String id,
                                          @RequestBody UserPatch payload,
                                          HttpServletRequest request) {
        SsoUser actor = requireAdmin(request);
        return Map.of("user", admin.updateUser(actor.getId(), id, payload.role(), payload.status()));
    }

    @PostMapping("/users/{id}/kick")
    public Map<String, Object> kick(@PathVariable String id, HttpServletRequest request) {
        requireAdmin(request);
        return Map.of("ok", true, "revoked", admin.kick(id));
    }

    @GetMapping("/clients")
    public Map<String, Object> clients(HttpServletRequest request) {
        requireAdmin(request);
        return Map.of("items", admin.clients());
    }

    @PatchMapping("/clients/{clientId}")
    public Map<String, Object> review(@PathVariable String clientId,
                                      @RequestBody ClientPatch payload,
                                      HttpServletRequest request) {
        SsoUser actor = requireAdmin(request);
        return Map.of("client", admin.review(actor.getId(), clientId, payload.reviewStatus(),
                payload.reviewNote(), payload.enabled(), payload.requireGrant(), payload.name(),
                payload.description(), payload.homepage(), payload.redirectUris()));
    }

    public record GrantCreate(String userId, String clientId, String note) {
    }

    @GetMapping("/grants")
    public Map<String, Object> grants(@RequestParam(value = "clientId", required = false) String clientId,
                                      HttpServletRequest request) {
        requireAdmin(request);
        return Map.of("items", admin.grants(clientId));
    }

    /** 管理员为用户开通某站点的登录授权 */
    @PostMapping("/grants")
    public Map<String, Object> createGrant(@RequestBody GrantCreate payload, HttpServletRequest request) {
        SsoUser actor = requireAdmin(request);
        boolean created = admin.grantAccess(actor.getId(), payload.userId(), payload.clientId(), payload.note());
        return Map.of("ok", true, "created", created, "items", admin.grants(null));
    }

    @DeleteMapping("/grants")
    public Map<String, Object> revokeGrant(@RequestParam String userId,
                                           @RequestParam String clientId,
                                           HttpServletRequest request) {
        requireAdmin(request);
        boolean removed = admin.revokeGrant(userId, clientId);
        if (!removed) {
            throw ApiException.notFound("没有这条授权记录");
        }
        return Map.of("ok", true);
    }

    private SsoUser requireAdmin(HttpServletRequest request) {
        SsoUser user = sessions.requireUser(request);
        if (!"admin".equals(user.getRole())) {
            throw ApiException.forbidden("只有管理员可以访问管理台");
        }
        return user;
    }
}
