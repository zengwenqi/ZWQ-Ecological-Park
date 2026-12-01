package com.agenthub.sso.oidc;

import com.agenthub.sso.common.Crypto;
import com.agenthub.sso.user.SsoUser;
import com.agenthub.sso.user.SsoUserService;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.jsonwebtoken.Claims;
import jakarta.servlet.http.HttpServletRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseCookie;
import org.springframework.http.ResponseEntity;
import org.springframework.util.StringUtils;
import org.springframework.web.bind.annotation.CookieValue;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.net.URI;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * OIDC 标准端点：发现、JWKS、授权、令牌、用户信息、登出。
 *
 * <p>授权码 + PKCE 是唯一入口。{@code /oidc/authorize} 只做参数校验与状态机，
 * 需要人参与的环节（登录、确认授权、跳回三方）都交给身份中心前端：
 * 校验通过后 302 到 {@code /authorize?request_id=...}，前端再调 /api/oidc/* 完成。</p>
 *
 * <p>已经登录且此前授权过的站点会静默发码，用户看不到任何中间页——
 * 这正是「登录一次，全站通行」的实现方式。</p>
 */
@RestController
public class OidcController {

    private static final Logger log = LoggerFactory.getLogger(OidcController.class);

    private final OidcProperties properties;
    private final OidcStore store;
    private final OidcKeyService keyService;
    private final ClientRegistry clients;
    private final SsoUserService users;
    private final SsoTokenService tokens;
    private final SsoSessionService sessions;
    private final SsoGrantService grants;
    private final OidcFlowService flow;
    private final ObjectMapper mapper;

    public OidcController(OidcProperties properties,
                          OidcStore store,
                          OidcKeyService keyService,
                          ClientRegistry clients,
                          SsoUserService users,
                          SsoTokenService tokens,
                          SsoSessionService sessions,
                          SsoGrantService grants,
                          OidcFlowService flow,
                          ObjectMapper mapper) {
        this.properties = properties;
        this.store = store;
        this.keyService = keyService;
        this.clients = clients;
        this.users = users;
        this.tokens = tokens;
        this.sessions = sessions;
        this.grants = grants;
        this.flow = flow;
        this.mapper = mapper;
    }

    // ------------------------------------------------------------------ 发现

    @GetMapping(value = "/.well-known/openid-configuration", produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<String> discovery() {
        String issuer = properties.issuer();
        Map<String, Object> doc = new LinkedHashMap<>();
        doc.put("issuer", issuer);
        doc.put("authorization_endpoint", issuer + "/oidc/authorize");
        doc.put("token_endpoint", issuer + "/oidc/token");
        doc.put("userinfo_endpoint", issuer + "/oidc/userinfo");
        doc.put("jwks_uri", issuer + "/oidc/jwks");
        doc.put("end_session_endpoint", issuer + "/oidc/logout");
        doc.put("response_types_supported", List.of("code"));
        doc.put("grant_types_supported", List.of("authorization_code", "refresh_token"));
        doc.put("subject_types_supported", List.of("public"));
        doc.put("id_token_signing_alg_values_supported", List.of("RS256"));
        doc.put("scopes_supported", List.of("openid", "profile", "email"));
        doc.put("token_endpoint_auth_methods_supported", List.of("client_secret_basic", "client_secret_post"));
        doc.put("code_challenge_methods_supported", List.of("S256"));
        doc.put("claims_supported", List.of("sub", "iss", "aud", "exp", "iat", "auth_time", "nonce",
                "sid", "name", "preferred_username", "email", "picture", "role"));
        return json(HttpStatus.OK, doc);
    }

    @GetMapping(value = "/oidc/jwks", produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<String> jwks() {
        return json(HttpStatus.OK, keyService.jwks());
    }

    @GetMapping(value = "/api/health", produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<String> health() {
        return json(HttpStatus.OK, Map.of("status", "UP", "service", "agenthub-sso",
                "issuer", properties.issuer()));
    }

    // -------------------------------------------------------------- 授权端点

    @GetMapping(value = "/oidc/authorize")
    public ResponseEntity<String> authorize(HttpServletRequest request) {
        if (!properties.enabled()) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND)
                    .contentType(MediaType.TEXT_HTML)
                    .body("<!doctype html><meta charset=\"utf-8\"><title>统一登录未启用</title>"
                            + "<p style=\"font-family:system-ui;padding:48px\">统一登录未启用。</p>");
        }

        String requestId = request.getParameter("request_id");
        OidcStore.Pending pending;
        ClientRegistry.Client client;

        if (StringUtils.hasText(requestId)) {
            pending = store.findPending(requestId);
            if (pending == null) {
                return spaError(400, "登录请求已过期", "这个登录链接在 10 分钟内没有完成，请回到应用重新发起。");
            }
            client = clients.find(pending.clientId());
            if (client == null) {
                return spaError(400, "接入方无效", "该客户端已停用或移除。");
            }
        } else {
            client = clients.find(request.getParameter("client_id"));
            if (client == null) {
                // 客户端身份未确认时绝不重定向，避免开放重定向
                return spaError(400, "未知的接入方", "client_id 未在身份中心注册。");
            }
            String redirectUri = request.getParameter("redirect_uri");
            if (redirectUri == null || !client.redirectUris().contains(redirectUri)) {
                return spaError(400, "回调地址不合法", "redirect_uri 不在该客户端的白名单内。");
            }
            String state = request.getParameter("state");
            if (!"code".equals(request.getParameter("response_type"))) {
                return redirect(errorRedirect(redirectUri, "unsupported_response_type", state));
            }
            String challenge = request.getParameter("code_challenge");
            String method = request.getParameter("code_challenge_method");
            if (StringUtils.hasText(challenge) && !"S256".equals(method)) {
                return redirect(errorRedirect(redirectUri, "invalid_request", state));
            }
            if (!StringUtils.hasText(challenge) && client.publicClient()) {
                return redirect(errorRedirect(redirectUri, "invalid_request", state));
            }
            requestId = Crypto.randomToken();
            pending = new OidcStore.Pending(client.clientId(), client.name(), redirectUri, state,
                    request.getParameter("nonce"), defaultScope(request.getParameter("scope")),
                    challenge, method, request.getParameter("prompt"), request.getParameter("login_hint"));
            store.savePending(requestId, pending);
        }

        boolean forceLogin = "login".equalsIgnoreCase(pending.prompt());
        SsoSessionService.Current current = forceLogin
                ? new SsoSessionService.Current(null, null)
                : sessions.current(request);

        if (current.loggedIn()) {
            boolean settled = grants.exists(current.user().getId(), pending.clientId());
            if (settled) {
                // 已授权过：不再打扰用户，直接发码回站点
                String code = flow.issueTicket(requestId, pending, current.sso());
                log.debug("静默授权 clientId={} username={}", pending.clientId(), current.user().getUsername());
                return redirect(flow.callback(pending, code));
            }
            if ("none".equalsIgnoreCase(pending.prompt())) {
                return redirect(errorRedirect(pending.redirectUri(), "consent_required", pending.state()));
            }
        } else if ("none".equalsIgnoreCase(pending.prompt())) {
            return redirect(errorRedirect(pending.redirectUri(), "login_required", pending.state()));
        }

        return redirect(consentUrl(requestId, pending));
    }

    /** 旧的 SSR 登录页已下线，保留路径做兼容跳转 */
    @GetMapping("/oidc/login")
    public ResponseEntity<String> legacyLogin(@RequestParam(value = "request_id", required = false) String requestId) {
        if (!StringUtils.hasText(requestId)) {
            return redirect(properties.issuer() + "/login");
        }
        OidcStore.Pending pending = store.findPending(requestId);
        if (pending == null) {
            return spaError(400, "登录请求已过期", "请回到应用重新点击登录。");
        }
        return redirect(consentUrl(requestId, pending));
    }

    // -------------------------------------------------------------- 令牌端点

    @PostMapping(value = "/oidc/token", consumes = MediaType.APPLICATION_FORM_URLENCODED_VALUE,
            produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<String> token(HttpServletRequest request) {
        String grantType = request.getParameter("grant_type");
        String[] basic = basicAuth(request.getHeader(HttpHeaders.AUTHORIZATION));
        String clientId = basic != null ? basic[0] : request.getParameter("client_id");
        String clientSecret = basic != null ? basic[1] : request.getParameter("client_secret");

        ClientRegistry.Client client = clients.find(clientId);
        if (client == null) {
            return oauthError(HttpStatus.UNAUTHORIZED, "invalid_client", "客户端未注册");
        }
        if (!clients.verifySecret(client, clientSecret)) {
            return oauthError(HttpStatus.UNAUTHORIZED, "invalid_client", "客户端密钥不正确");
        }

        try {
            return switch (grantType == null ? "" : grantType) {
                case "authorization_code" -> exchangeCode(client, request);
                case "refresh_token" -> refresh(client, request);
                default -> oauthError(HttpStatus.BAD_REQUEST, "unsupported_grant_type", "仅支持授权码与刷新令牌");
            };
        } catch (com.agenthub.sso.common.ApiException ex) {
            return oauthError(ex.status(), "invalid_grant", ex.getMessage());
        }
    }

    private ResponseEntity<String> exchangeCode(ClientRegistry.Client client, HttpServletRequest request) {
        String redirectUri = request.getParameter("redirect_uri");
        OidcStore.Code code = store.consumeCode(request.getParameter("code"));
        if (code == null) {
            return oauthError(HttpStatus.BAD_REQUEST, "invalid_grant", "授权码无效或已使用");
        }
        if (!code.clientId().equals(client.clientId())) {
            return oauthError(HttpStatus.BAD_REQUEST, "invalid_grant", "授权码不属于该客户端");
        }
        if (redirectUri != null && !redirectUri.equals(code.redirectUri())) {
            return oauthError(HttpStatus.BAD_REQUEST, "invalid_grant", "redirect_uri 与授权时不一致");
        }
        if (StringUtils.hasText(code.codeChallenge())) {
            String verifier = request.getParameter("code_verifier");
            if (!StringUtils.hasText(verifier) || !Crypto.constantTimeEquals(code.codeChallenge(), Crypto.s256(verifier))) {
                return oauthError(HttpStatus.BAD_REQUEST, "invalid_grant", "PKCE 校验失败");
            }
        }

        SsoUser user = users.findById(code.userId());
        if (user == null || !user.active()) {
            return oauthError(HttpStatus.BAD_REQUEST, "invalid_grant", "账号不可用");
        }
        return issueTokens(client, user, code.sid(), code.rememberMe(), code.authTime(), code.nonce(), code.scope());
    }

    private ResponseEntity<String> refresh(ClientRegistry.Client client, HttpServletRequest request) {
        SsoTokenService.RefreshPayload payload;
        try {
            payload = tokens.verifyRefresh(request.getParameter("refresh_token"));
        } catch (IllegalArgumentException ex) {
            return oauthError(HttpStatus.BAD_REQUEST, "invalid_grant", "刷新令牌无效或已过期");
        }
        if (!store.consumeRefresh(payload.jti())) {
            return oauthError(HttpStatus.BAD_REQUEST, "invalid_grant", "刷新令牌已使用或已登出");
        }
        OidcStore.Sso sso = store.findSso(payload.sid());
        if (sso == null) {
            return oauthError(HttpStatus.BAD_REQUEST, "invalid_grant", "会话已结束");
        }
        SsoUser user = users.findById(payload.userId());
        if (user == null || !user.active()) {
            return oauthError(HttpStatus.BAD_REQUEST, "invalid_grant", "账号不可用");
        }
        return issueTokens(client, user, payload.sid(), sso.rememberMe(), sso.authTime(), null,
                defaultScope(null));
    }

    private ResponseEntity<String> issueTokens(ClientRegistry.Client client, SsoUser user, String sid,
                                               boolean rememberMe, long authTime, String nonce, String scope) {
        SsoTokenService.Issued access = tokens.accessToken(user, sid, scope);
        SsoTokenService.Issued refresh = tokens.refreshToken(user, sid, rememberMe);
        Duration ttl = rememberMe ? Duration.ofDays(7) : Duration.ofHours(12);
        store.saveRefresh(refresh.jti(), user.getId(), ttl);
        String idToken = tokens.idToken(client, user, sid, authTime, nonce, scope);

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("access_token", access.token());
        body.put("token_type", "Bearer");
        body.put("expires_in", Duration.between(Instant.now(), access.expiresAt()).toSeconds());
        body.put("refresh_token", refresh.token());
        body.put("id_token", idToken);
        body.put("scope", scope);
        return json(HttpStatus.OK, body);
    }

    @GetMapping(value = "/oidc/userinfo", produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<String> userinfo(HttpServletRequest request) {
        String authorization = request.getHeader(HttpHeaders.AUTHORIZATION);
        if (authorization == null || !authorization.regionMatches(true, 0, "Bearer ", 0, 7)) {
            return json(HttpStatus.UNAUTHORIZED, Map.of("error", "invalid_token"));
        }
        Claims claims;
        try {
            claims = tokens.verifyAccess(authorization.substring(7).trim());
        } catch (IllegalArgumentException ex) {
            return json(HttpStatus.UNAUTHORIZED, Map.of("error", "invalid_token"));
        }
        SsoUser user = users.findById(claims.getSubject());
        if (user == null || !user.active()) {
            return json(HttpStatus.UNAUTHORIZED, Map.of("error", "invalid_token"));
        }
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("sub", user.getId());
        body.put("preferred_username", user.getUsername());
        body.put("name", user.displayName());
        body.put("role", user.getRole());
        if (user.getEmail() != null) {
            body.put("email", user.getEmail());
            body.put("email_verified", true);
        }
        if (user.getAvatarUrl() != null) {
            body.put("picture", user.getAvatarUrl());
        }
        return json(HttpStatus.OK, body);
    }

    // -------------------------------------------------------------- 登出与会话

    @GetMapping(value = "/oidc/logout")
    public ResponseEntity<String> logout(@RequestParam(value = "post_logout_redirect_uri", required = false) String postLogout,
                                         @RequestParam(value = "state", required = false) String state,
                                         @CookieValue(value = SsoSessionService.COOKIE, required = false) String sid,
                                         HttpServletRequest request) {
        OidcStore.Sso sso = store.findSso(sid);
        sessions.end(sid);
        if (sso != null) {
            log.info("统一登出 username={}", sso.username());
        }

        ResponseCookie expired = sessions.cookie("", request, Duration.ZERO);
        if (StringUtils.hasText(postLogout) && allowedLogoutRedirect(postLogout)) {
            String target = postLogout;
            if (StringUtils.hasText(state)) {
                target = flow.append(target, Map.of("state", state));
            }
            return redirect(target, expired);
        }
        return redirect(properties.issuer() + "/login?loggedOut=1", expired);
    }

    @GetMapping(value = "/oidc/session", produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<String> session(@CookieValue(value = SsoSessionService.COOKIE, required = false) String sid,
                                          HttpServletRequest request) {
        SsoSessionService.Current current = sessions.current(request);
        if (!current.loggedIn()) {
            return json(HttpStatus.OK, Map.of("loggedIn", false));
        }
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("loggedIn", true);
        body.put("user", Map.of(
                "id", current.user().getId(),
                "username", current.user().getUsername(),
                "nickname", current.user().displayName(),
                "avatarUrl", current.user().getAvatarUrl() == null ? "" : current.user().getAvatarUrl(),
                "role", current.user().getRole()));
        return json(HttpStatus.OK, body);
    }

    // ------------------------------------------------------------------ 工具

    private String consentUrl(String requestId, OidcStore.Pending pending) {
        String url = properties.issuer() + "/authorize?request_id=" + URLEncoder.encode(requestId, StandardCharsets.UTF_8);
        if (StringUtils.hasText(pending.loginHint())) {
            url += "&login_hint=" + URLEncoder.encode(pending.loginHint(), StandardCharsets.UTF_8);
        }
        return url;
    }

    /** 参数错误时也回到身份中心前端：统一视觉，且不会向未验证的地址重定向 */
    private ResponseEntity<String> spaError(int status, String title, String detail) {
        String url = properties.issuer() + "/oops?code=" + status
                + "&title=" + URLEncoder.encode(title, StandardCharsets.UTF_8)
                + "&detail=" + URLEncoder.encode(detail, StandardCharsets.UTF_8);
        return redirect(url);
    }

    private boolean allowedLogoutRedirect(String uri) {
        return properties.clients().stream()
                .anyMatch(client -> client.postLogoutRedirectUris().contains(uri));
    }

    private String defaultScope(String scope) {
        return StringUtils.hasText(scope) ? scope : "openid profile email";
    }

    private ResponseEntity<String> redirect(String location) {
        return ResponseEntity.status(HttpStatus.FOUND).location(URI.create(location)).build();
    }

    private ResponseEntity<String> redirect(String location, ResponseCookie cookie) {
        return ResponseEntity.status(HttpStatus.FOUND)
                .location(URI.create(location))
                .header(HttpHeaders.SET_COOKIE, cookie.toString())
                .build();
    }

    private ResponseEntity<String> json(HttpStatus status, Object body) {
        try {
            return ResponseEntity.status(status).contentType(MediaType.APPLICATION_JSON)
                    .body(mapper.writeValueAsString(body));
        } catch (Exception ex) {
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body("{\"error\":\"serialize_failed\"}");
        }
    }

    private ResponseEntity<String> oauthError(HttpStatus status, String error, String description) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("error", error);
        if (description != null) {
            body.put("error_description", description);
        }
        return json(status, body);
    }

    private String errorRedirect(String redirectUri, String error, String state) {
        Map<String, String> params = new LinkedHashMap<>();
        params.put("error", error);
        if (state != null) {
            params.put("state", state);
        }
        return flow.append(redirectUri, params);
    }

    private String[] basicAuth(String header) {
        if (header == null || !header.regionMatches(true, 0, "Basic ", 0, 6)) {
            return null;
        }
        try {
            String raw = new String(Base64.getDecoder().decode(header.substring(6).trim()), StandardCharsets.UTF_8);
            int split = raw.indexOf(':');
            if (split < 0) {
                return null;
            }
            return new String[]{
                    URLDecoder.decode(raw.substring(0, split), StandardCharsets.UTF_8),
                    URLDecoder.decode(raw.substring(split + 1), StandardCharsets.UTF_8)};
        } catch (RuntimeException ex) {
            return null;
        }
    }
}
