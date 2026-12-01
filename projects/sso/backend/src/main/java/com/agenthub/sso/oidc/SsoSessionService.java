package com.agenthub.sso.oidc;

import com.agenthub.sso.common.Crypto;
import com.agenthub.sso.user.SsoUser;
import com.agenthub.sso.user.SsoUserService;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.ResponseCookie;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

/**
 * 统一登录会话：Cookie、建立、读取、结束，以及按用户列出登录设备。
 *
 * <p>Cookie 里只放随机 sid，会话内容在 Redis；因此登出、改密、下线设备都能立即生效，
 * 不需要等 Cookie 自己过期。sid 本身绝不进前端存储。</p>
 */
@Service
public class SsoSessionService {

    public static final String COOKIE = "ah_sso";

    private final OidcStore store;
    private final OidcProperties properties;
    private final SsoUserService users;

    public SsoSessionService(OidcStore store, OidcProperties properties, SsoUserService users) {
        this.store = store;
        this.properties = properties;
        this.users = users;
    }

    /** 当前请求的身份：null 表示未登录 */
    public record Current(OidcStore.Sso sso, SsoUser user) {
        public boolean loggedIn() {
            return sso != null && user != null;
        }
    }

    /** 账号中心「登录设备」条目：对外只给哈希短 id，不给原始 sid */
    public record DeviceView(String id,
                             String device,
                             long loginAt,
                             boolean current,
                             boolean rememberMe) {
    }

    /**
     * 当前会话的授权码视图。
     *
     * <p>{@code code} 由 sid 单向派生，只用于展示与核对，拿它伪造不了 Cookie；
     * 到期时间取 Redis 真实 TTL，因此反映的是滑动续期后的剩余时间。</p>
     */
    public record CredentialView(String code,
                                 String device,
                                 long issuedAt,
                                 long expiresAt,
                                 long ttlSeconds,
                                 boolean rememberMe) {
    }

    public Current current(HttpServletRequest request) {
        String sid = cookieValue(request);
        OidcStore.Sso sso = store.findSso(sid);
        if (sso == null) {
            return new Current(null, null);
        }
        SsoUser user = users.findById(sso.userId());
        if (user == null || !user.active()) {
            store.deleteSso(sid);
            store.unindexSession(sso.userId(), sid);
            return new Current(null, null);
        }
        return new Current(sso, user);
    }

    public SsoUser requireUser(HttpServletRequest request) {
        Current current = current(request);
        if (!current.loggedIn()) {
            throw com.agenthub.sso.common.ApiException.unauthorized("请先登录");
        }
        return current.user();
    }

    /** 建立会话并返回 sid，调用方负责把 Cookie 写回响应 */
    public String start(SsoUser user, boolean rememberMe, String deviceType) {
        String sid = Crypto.randomToken();
        long authTime = Instant.now().getEpochSecond();
        store.saveSso(sid, new OidcStore.Sso(sid, user.getId(), user.getUsername(), user.getRole(),
                StringUtils.hasText(deviceType) ? deviceType : "web", rememberMe, authTime));
        store.indexSession(user.getId(), sid);
        users.touchLogin(user.getId());
        return sid;
    }

    public void end(String sid) {
        if (!StringUtils.hasText(sid)) {
            return;
        }
        OidcStore.Sso sso = store.findSso(sid);
        if (sso != null) {
            store.unindexSession(sso.userId(), sid);
        }
        store.deleteSso(sid);
    }

    /**
     * 下线某台设备。返回 true 表示确实结束了一个会话。
     * 只允许操作自己名下的会话，避免拿别人的哈希猜 sid。
     */
    public boolean revoke(String userId, String deviceId) {
        for (String sid : store.sessionIds(userId)) {
            if (Crypto.sha256(sid).startsWith(deviceId)) {
                store.deleteSso(sid);
                store.unindexSession(userId, sid);
                return true;
            }
        }
        return false;
    }

    /** 除保留 sid 外全部下线，用于改密后的「踢掉其他设备」 */
    public int revokeOthers(String userId, String keepSid) {
        int removed = 0;
        for (String sid : store.sessionIds(userId)) {
            if (sid.equals(keepSid)) {
                continue;
            }
            store.deleteSso(sid);
            store.unindexSession(userId, sid);
            removed++;
        }
        return removed;
    }

    /** 该用户全部下线：管理台踢人、禁用账号时使用 */
    public int revokeAll(String userId) {
        int removed = 0;
        for (String sid : store.sessionIds(userId)) {
            store.deleteSso(sid);
            store.unindexSession(userId, sid);
            removed++;
        }
        return removed;
    }

    /** 当前会话的授权码：登录后账号中心展示，供用户核对自己这一条有效凭据 */
    public CredentialView credential(HttpServletRequest request) {
        Current current = current(request);
        if (!current.loggedIn()) {
            throw com.agenthub.sso.common.ApiException.unauthorized("请先登录");
        }
        String sid = cookieValue(request);
        long ttl = store.ttlSeconds(sid);
        long now = Instant.now().getEpochSecond();
        return new CredentialView(credentialCode(sid), current.sso().deviceType(),
                current.sso().authTime(), ttl > 0 ? now + ttl : now, Math.max(ttl, 0),
                current.sso().rememberMe());
    }

    /** 由 sid 单向派生的展示码：不可逆、不可用于认证，避免把 Cookie 值暴露给页面脚本 */
    private static String credentialCode(String sid) {
        String hex = Crypto.sha256(sid).toUpperCase(Locale.ROOT);
        return "SSO-" + hex.substring(0, 4) + "-" + hex.substring(4, 8) + "-"
                + hex.substring(8, 12) + "-" + hex.substring(12, 16);
    }

    public List<DeviceView> devices(String userId, String currentSid) {
        List<DeviceView> views = new ArrayList<>();
        for (String sid : store.sessionIds(userId)) {
            OidcStore.Sso sso = store.findSso(sid);
            if (sso == null) {
                store.unindexSession(userId, sid);
                continue;
            }
            views.add(new DeviceView(Crypto.sha256(sid).substring(0, 16), sso.deviceType(),
                    sso.authTime(), sid.equals(currentSid), sso.rememberMe()));
        }
        views.sort(Comparator.comparingLong(DeviceView::loginAt).reversed());
        return views;
    }

    public ResponseCookie cookie(String sid, HttpServletRequest request, Duration maxAge) {
        return ResponseCookie.from(COOKIE, sid)
                .httpOnly(true)
                .secure(request.isSecure())
                .sameSite("Lax")
                .path("/")
                .maxAge(maxAge)
                .build();
    }

    public String cookieValue(HttpServletRequest request) {
        if (request.getCookies() == null) {
            return null;
        }
        for (var cookie : request.getCookies()) {
            if (COOKIE.equals(cookie.getName())) {
                return cookie.getValue();
            }
        }
        return null;
    }

    public static LocalDateTime fromEpoch(long epochSecond) {
        return LocalDateTime.ofInstant(Instant.ofEpochSecond(epochSecond), ZoneOffset.UTC);
    }
}
