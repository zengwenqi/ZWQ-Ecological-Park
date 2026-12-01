package com.agenthub.blog.oidc;

import com.agenthub.blog.common.api.Result;
import com.agenthub.blog.common.error.UnauthorizedException;
import com.agenthub.blog.dto.AuthTokenView;
import com.agenthub.blog.dto.UserView;
import com.agenthub.blog.entity.BlogUser;
import com.agenthub.blog.service.BlogTokenService;
import com.agenthub.blog.service.UserService;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 博客侧的 OIDC 登录入口。
 *
 * <p>浏览器只与博客域名交互：点登录 → 跳统一身份 → 回调到后端 → 换票 → 回前端。
 * 令牌不放进 URL 查询串，回调后用一个一次性 ticket 完成交接。</p>
 */
@RestController
@RequestMapping("/blog/v1/auth/oidc")
public class OidcLoginController {

    private static final String TICKET_PREFIX = "blog:oidc:ticket:";

    private static final HttpClient HTTP = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(5))
            .build();

    private final BlogOidcProperties properties;
    private final OidcClientService oidc;
    private final UserService userService;
    private final BlogTokenService tokenService;
    private final com.agenthub.blog.config.BlogJwtVerifier jwtVerifier;
    private final StringRedisTemplate redis;
    private final ObjectMapper mapper;

    public OidcLoginController(BlogOidcProperties properties,
                               OidcClientService oidc,
                               UserService userService,
                               BlogTokenService tokenService,
                               com.agenthub.blog.config.BlogJwtVerifier jwtVerifier,
                               StringRedisTemplate redis,
                               ObjectMapper mapper) {
        this.properties = properties;
        this.oidc = oidc;
        this.userService = userService;
        this.tokenService = tokenService;
        this.jwtVerifier = jwtVerifier;
        this.redis = redis;
        this.mapper = mapper;
    }

    private record Ticket(String accessToken, String refreshToken) {
    }

    @GetMapping("/status")
    public Result<Map<String, Object>> status() {
        return Result.ok(Map.of(
                "enabled", properties.enabled(),
                "clientId", properties.clientId(),
                "issuer", properties.issuer()));
    }

    /** 发起登录：redirect 只接受站内路径，避免被当成开放重定向；silent=1 时静默探测 SSO 会话 */
    @GetMapping("/login")
    public ResponseEntity<Void> login(@RequestParam(value = "redirect", required = false) String redirect,
                                      @RequestParam(value = "silent", required = false) String silent)
            throws IOException {
        if (!properties.enabled()) {
            return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).build();
        }
        boolean quiet = "1".equals(silent) || "true".equalsIgnoreCase(silent);
        String location = oidc.begin(safeRedirect(redirect), quiet ? "none" : null);
        return ResponseEntity.status(HttpStatus.FOUND).location(URI.create(location)).build();
    }

    /** 身份服务回调：换令牌、同步镜像、发站内会话，最后把一次性 ticket 交给前端 */
    @GetMapping("/callback")
    public void callback(@RequestParam(value = "code", required = false) String code,
                         @RequestParam(value = "state", required = false) String state,
                         @RequestParam(value = "error", required = false) String error,
                         HttpServletResponse response) throws IOException {
        OidcClientService.PendingState pending = oidc.pending(state);
        boolean silent = pending != null && pending.silent();
        String after = pending != null && pending.redirectAfter() != null ? pending.redirectAfter() : "/";

        if (error != null && !error.isBlank()) {
            oidc.dropState(state);
            if (silent) {
                // 静默探测失败：不打扰用户，回到原页面按游客继续，前端标记本次会话不再重试
                response.sendRedirect(silentFallback(after));
                return;
            }
            response.sendRedirect(properties.frontendBase() + "/auth/callback?error=" + encode(error));
            return;
        }

        OidcClientService.LoginResult result;
        try {
            result = oidc.complete(code, state);
        } catch (RuntimeException ex) {
            if (silent) {
                response.sendRedirect(silentFallback(after));
                return;
            }
            throw ex;
        }
        BlogUser user = userService.syncSso(
                result.identity().sub(),
                result.identity().username(),
                result.identity().nickname(),
                result.identity().email(),
                result.identity().avatar(),
                result.identity().role());

        BlogTokenService.Issued access = tokenService.accessToken(user);
        BlogTokenService.Issued refresh = tokenService.refreshToken(user);
        tokenService.remember(refresh);

        String ticket = java.util.UUID.randomUUID().toString().replace("-", "");
        try {
            redis.opsForValue().set(TICKET_PREFIX + ticket,
                    mapper.writeValueAsString(new Ticket(access.token(), refresh.token())),
                    properties.ticketTtl());
        } catch (Exception ex) {
            throw new IllegalStateException("无法保存登录票据", ex);
        }

        StringBuilder target = new StringBuilder(properties.frontendBase())
                .append("/auth/callback?ticket=").append(encode(ticket));
        if (result.redirectAfter() != null && result.redirectAfter().startsWith("/")) {
            target.append("&redirect=").append(encode(result.redirectAfter()));
        }
        response.sendRedirect(target.toString());
    }

    /** ticket 一次性换取站内令牌 */
    @PostMapping("/exchange")
    public Result<AuthTokenView> exchange(@RequestBody Map<String, String> body) {
        String ticket = body == null ? null : body.get("ticket");
        if (ticket == null || ticket.isBlank()) {
            throw new UnauthorizedException("登录票据缺失，请重新登录");
        }
        String json = redis.opsForValue().getAndDelete(TICKET_PREFIX + ticket);
        if (json == null) {
            throw new UnauthorizedException("登录票据已失效，请重新登录");
        }
        Ticket stored;
        try {
            stored = mapper.readValue(json, Ticket.class);
        } catch (Exception ex) {
            throw new UnauthorizedException("登录票据无法解析，请重新登录");
        }
        Long userId = parseSubject(stored.accessToken());
        BlogUser user = userService.find(userId);
        if (user == null) {
            throw new UnauthorizedException("账号不存在，请重新登录");
        }
        return Result.ok(new AuthTokenView(stored.accessToken(), stored.refreshToken(),
                tokenService.accessTtlSeconds(), UserView.from(user), null, null));
    }

    /**
     * App 单点登录：客户端把统一身份会话 Cookie 交来，服务端向身份中心确认后直接签发博客令牌。
     *
     * <p>浏览器预览经同源代理时 Cookie 会自动带上，请求体可以为空；原生端由客户端手动回带，
     * 放在请求体 {@code cookie} 字段里。服务端只把该 Cookie 用于一次会话校验，不做存储。</p>
     */
    @PostMapping("/session")
    public Result<AuthTokenView> session(@RequestBody(required = false) Map<String, String> body,
                                         HttpServletRequest request) {
        String cookie = request.getHeader("Cookie");
        if ((cookie == null || cookie.isBlank()) && body != null) {
            cookie = body.get("cookie");
        }
        if (cookie == null || cookie.isBlank()) {
            throw new UnauthorizedException("缺少统一身份会话，请先登录");
        }

        Map<String, Object> session = fetchSsoSession(cookie);
        if (!Boolean.TRUE.equals(session.get("loggedIn"))) {
            throw new UnauthorizedException("统一身份未登录或会话已过期");
        }
        Object rawUser = session.get("user");
        if (!(rawUser instanceof Map<?, ?> user)) {
            throw new UnauthorizedException("统一身份未返回账号信息");
        }

        BlogUser local = userService.syncSso(
                text(user.get("id")),
                text(user.get("username")),
                text(user.get("nickname")),
                text(user.get("email")),
                text(user.get("avatarUrl")),
                text(user.get("role")));

        BlogTokenService.Issued access = tokenService.accessToken(local);
        BlogTokenService.Issued refresh = tokenService.refreshToken(local);
        tokenService.remember(refresh);
        return Result.ok(new AuthTokenView(access.token(), refresh.token(),
                tokenService.accessTtlSeconds(), UserView.from(local), null, null));
    }

    private Map<String, Object> fetchSsoSession(String cookie) {
        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create(properties.issuer() + "/api/auth/session"))
                .timeout(Duration.ofSeconds(5))
                .header("Cookie", cookie)
                .header("Accept", "application/json")
                .GET()
                .build();
        try {
            HttpResponse<String> response = HTTP.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() != 200) {
                throw new UnauthorizedException("统一身份会话校验失败");
            }
            return mapper.readValue(response.body(), new TypeReference<Map<String, Object>>() {
            });
        } catch (UnauthorizedException ex) {
            throw ex;
        } catch (Exception ex) {
            throw new UnauthorizedException("统一身份服务暂不可用");
        }
    }

    private String text(Object value) {
        return value == null ? null : String.valueOf(value);
    }

    /** 单点登出：交给身份服务结束 SSO 会话，再回到站点 */
    @GetMapping("/logout")
    public ResponseEntity<Void> logout(@RequestParam(value = "redirect", required = false) String redirect) {
        String location = oidc.logoutUrl(safeRedirect(redirect));
        return ResponseEntity.status(HttpStatus.FOUND).location(URI.create(location)).build();
    }

    private Long parseSubject(String token) {
        try {
            return jwtVerifier.verifyAnyRole("Bearer " + token).userId();
        } catch (RuntimeException ex) {
            return null;
        }
    }

    private String safeRedirect(String redirect) {
        if (redirect == null || redirect.isBlank()) {
            return "/";
        }
        String value = redirect.trim();
        if (!value.startsWith("/") || value.startsWith("//")) {
            return "/";
        }
        return value.length() > 300 ? "/" : value;
    }

    /** 静默失败回退：直接回到原页面，前端已在发起时标记本次会话不再重试 */
    private String silentFallback(String redirectAfter) {
        return properties.frontendBase() + safeRedirect(redirectAfter);
    }

    private String encode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }
}
