package com.agenthub.sso.account;

import com.agenthub.sso.auth.PasswordPolicy;
import com.agenthub.sso.auth.UserView;
import com.agenthub.sso.common.ApiException;
import com.agenthub.sso.common.RsaCipher;
import com.agenthub.sso.oidc.SsoGrantService;
import com.agenthub.sso.oidc.SsoSessionService;
import com.agenthub.sso.user.SsoUser;
import com.agenthub.sso.user.SsoUserService;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.util.StringUtils;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 账号中心：资料、密码、已授权应用、登录设备。
 *
 * <p>所有接口都依赖 SSO Cookie，只能操作当前登录者自己的数据；
 * 会话 id 对外只暴露哈希前缀，撤销时在服务端反查。</p>
 */
@RestController
@RequestMapping("/api/account")
public class AccountController {

    private final SsoUserService users;
    private final SsoSessionService sessions;
    private final SsoGrantService grants;
    private final PasswordPolicy passwordPolicy;
    private final RsaCipher rsaCipher;

    public AccountController(SsoUserService users,
                             SsoSessionService sessions,
                             SsoGrantService grants,
                             PasswordPolicy passwordPolicy,
                             RsaCipher rsaCipher) {
        this.users = users;
        this.sessions = sessions;
        this.grants = grants;
        this.passwordPolicy = passwordPolicy;
        this.rsaCipher = rsaCipher;
    }

    public record ProfileRequest(String nickname, String avatarUrl) {
    }

    public record PasswordRequest(String currentPassword, String newPassword) {
    }

    @GetMapping
    public Map<String, Object> overview(HttpServletRequest request) {
        SsoUser user = sessions.requireUser(request);
        List<SsoGrantService.GrantView> grantViews = grants.list(user.getId());
        List<SsoSessionService.DeviceView> devices = sessions.devices(user.getId(), sessions.cookieValue(request));

        Map<String, Object> stats = new LinkedHashMap<>();
        stats.put("apps", grantViews.size());
        stats.put("devices", devices.size());

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("user", UserView.of(user));
        body.put("stats", stats);
        return body;
    }

    @PatchMapping("/profile")
    public Map<String, Object> updateProfile(@RequestBody ProfileRequest payload, HttpServletRequest request) {
        SsoUser user = sessions.requireUser(request);
        String nickname = payload.nickname() == null ? null : payload.nickname().trim();
        if (StringUtils.hasText(nickname)) {
            if (nickname.length() > 24) {
                throw ApiException.badRequest("昵称最多 24 个字");
            }
        }
        String avatarUrl = payload.avatarUrl() == null ? null : payload.avatarUrl().trim();
        if (StringUtils.hasText(avatarUrl) && avatarUrl.length() > 512) {
            throw ApiException.badRequest("头像地址过长");
        }
        SsoUser updated = users.updateProfile(user.getId(), nickname, avatarUrl);
        return Map.of("user", UserView.of(updated));
    }

    @PostMapping("/password")
    public Map<String, Object> changePassword(@RequestBody PasswordRequest payload, HttpServletRequest request) {
        SsoUser user = sessions.requireUser(request);
        // 两个密码字段都是 RSA 密文，解密后再比对与校验强度
        String current = rsaCipher.decryptOrThrow(payload.currentPassword());
        String next = rsaCipher.decryptOrThrow(payload.newPassword());
        if (!StringUtils.hasText(current)
                || users.authenticate(user.getUsername(), current) == null) {
            throw ApiException.badRequest("当前密码不正确");
        }
        if (current.equals(next)) {
            throw ApiException.badRequest("新密码不能与当前密码相同");
        }
        passwordPolicy.check(next, user.getUsername());
        users.updatePassword(user.getId(), next);

        // 改密后其他设备立即下线，当前浏览器保留，避免刚改完就被踢
        int revoked = sessions.revokeOthers(user.getId(), sessions.cookieValue(request));
        return Map.of("ok", true, "revoked", revoked);
    }

    /**
     * 当前有效的授权码：本浏览器这一条 SSO 会话 + 已授权接入方。
     *
     * <p>只对当前登录者可见，授权码是 sid 的派生短码，不能当作 Cookie 使用。</p>
     */
    @GetMapping("/credentials")
    public Map<String, Object> credentials(HttpServletRequest request) {
        SsoUser user = sessions.requireUser(request);
        List<SsoGrantService.GrantView> grantsForUser = grants.list(user.getId());
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("credential", sessions.credential(request));
        body.put("grants", grantsForUser);
        body.put("grantCount", grantsForUser.size());
        return body;
    }

    @GetMapping("/grants")
    public Map<String, Object> listGrants(HttpServletRequest request) {
        SsoUser user = sessions.requireUser(request);
        return Map.of("items", grants.list(user.getId()));
    }

    @DeleteMapping("/grants/{clientId}")
    public Map<String, Object> revokeGrant(@PathVariable String clientId, HttpServletRequest request) {
        SsoUser user = sessions.requireUser(request);
        boolean removed = grants.revoke(user.getId(), clientId);
        if (!removed) {
            throw ApiException.notFound("没有这条授权记录");
        }
        return Map.of("ok", true);
    }

    @GetMapping("/devices")
    public Map<String, Object> listDevices(HttpServletRequest request) {
        SsoUser user = sessions.requireUser(request);
        return Map.of("items", sessions.devices(user.getId(), sessions.cookieValue(request)));
    }

    @DeleteMapping("/devices/{deviceId}")
    public Map<String, Object> revokeDevice(@PathVariable String deviceId, HttpServletRequest request) {
        SsoUser user = sessions.requireUser(request);
        if (!sessions.revoke(user.getId(), deviceId)) {
            throw ApiException.notFound("这台设备已经下线");
        }
        return Map.of("ok", true);
    }
}
