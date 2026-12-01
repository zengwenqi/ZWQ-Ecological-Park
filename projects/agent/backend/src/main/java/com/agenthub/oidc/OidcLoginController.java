package com.agenthub.oidc;

import com.agenthub.auth.dto.LoginResponse;
import com.agenthub.auth.service.AuthService;
import com.agenthub.common.api.Result;
import com.agenthub.common.error.BusinessException;
import com.agenthub.common.error.ErrorCode;
import com.agenthub.user.entity.User;
import com.agenthub.user.service.UserService;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;
import java.util.UUID;

/**
 * 统一身份登录入口（标准 RP）。
 *
 * <p>认证结果不直接拼到前端地址上，而是换成一次性 ticket，再由前端用 ticket 交换控制面令牌，
 * 避免 access/refresh token 出现在浏览器历史与日志里。</p>
 */
@RestController
@RequestMapping("/auth/oidc")
public class OidcLoginController {

    private static final Logger log = LoggerFactory.getLogger(OidcLoginController.class);
    private static final String TICKET_PREFIX = "agent:oidc:ticket:";

    private final OidcProperties properties;
    private final OidcClientService oidc;
    private final UserService userService;
    private final AuthService authService;
    private final StringRedisTemplate redis;
    private final ObjectMapper mapper;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build();

    public OidcLoginController(OidcProperties properties, OidcClientService oidc, UserService userService,
                               AuthService authService, StringRedisTemplate redis, ObjectMapper mapper) {
        this.properties = properties;
        this.oidc = oidc;
        this.userService = userService;
        this.authService = authService;
        this.redis = redis;
        this.mapper = mapper;
    }

    /**
     * 浏览器整页跳转到身份中心，deviceId 随 state 一起暂存，回调时用于登记设备信任。
     * silent=1 时携带 prompt=none：身份中心已有会话就直接发码，无需用户再次确认。
     */
    @GetMapping("/login")
    public void login(@RequestParam(required = false) String redirect,
                      @RequestParam(required = false) String deviceId,
                      @RequestParam(required = false) String prompt,
                      @RequestParam(required = false) String silent,
                      HttpServletResponse response) throws IOException {
        if (!properties.enabled()) {
            response.sendRedirect(properties.frontendBase() + "/login?error=" + encode("统一身份登录未开启"));
            return;
        }
        boolean quiet = "1".equals(silent) || "true".equalsIgnoreCase(silent);
        try {
            response.sendRedirect(oidc.begin(safeRedirect(redirect), quiet ? "none" : prompt, deviceId));
        } catch (BusinessException ex) {
            log.warn("发起统一身份登录失败: {}", ex.getMessage());
            response.sendRedirect(properties.frontendBase() + "/login?error=" + encode(ex.getMessage()));
        }
    }

    /** 身份中心回调：换票 → 映射本地账号 → 签发控制面令牌 → 一次性 ticket 交还前端 */
    @GetMapping("/callback")
    public void callback(@RequestParam(required = false) String code,
                         @RequestParam(required = false) String state,
                         @RequestParam(required = false) String error,
                         HttpServletRequest request,
                         HttpServletResponse response) throws IOException {
        OidcClientService.PendingState pending = oidc.pending(state);
        boolean silent = pending != null && pending.silent();
        String after = pending != null && pending.redirectAfter() != null ? pending.redirectAfter() : "/";
        if (error != null || code == null || code.isBlank()) {
            oidc.dropState(state);
            if (silent) {
                // 身份中心有会话但尚未授权过该应用：直接转到授权确认页，避免把用户丢回账号密码登录
                if ("consent_required".equalsIgnoreCase(error)) {
                    response.sendRedirect(oidc.begin(after, null, pending.deviceId()));
                    return;
                }
                // 身份中心没有会话：回到登录页让用户自行选择统一身份或本地密码登录
                response.sendRedirect(silentFallback(after));
                return;
            }
            String reason = error == null || error.isBlank() ? "统一身份登录未完成" : error;
            response.sendRedirect(properties.frontendBase() + "/login?error=" + encode(reason));
            return;
        }
        try {
            OidcClientService.LoginResult result = oidc.complete(code, state);
            OidcClientService.Identity identity = result.identity();
            User user = userService.syncSso(properties.issuer(), identity.sub(), identity.username(),
                    identity.nickname(), identity.email(), identity.avatar(), identity.role());
            LoginResponse session = authService.ssoLogin(user, result.deviceId(), request);

            String ticket = UUID.randomUUID().toString().replace("-", "");
            redis.opsForValue().set(TICKET_PREFIX + ticket, mapper.writeValueAsString(session), properties.ticketTtl());

            String target = properties.frontendBase() + "/auth/callback?ticket=" + ticket;
            String redirectAfter = safeRedirect(result.redirectAfter());
            if (redirectAfter != null && !"/".equals(redirectAfter)) {
                target += "&redirect=" + encode(redirectAfter);
            }
            response.sendRedirect(target);
        } catch (BusinessException ex) {
            log.warn("统一身份回调处理失败: {}", ex.getMessage());
            if (silent) {
                response.sendRedirect(silentFallback(after));
                return;
            }
            response.sendRedirect(properties.frontendBase() + "/login?error=" + encode(ex.getMessage()));
        } catch (Exception ex) {
            log.error("统一身份回调处理异常", ex);
            if (silent) {
                response.sendRedirect(silentFallback(after));
                return;
            }
            response.sendRedirect(properties.frontendBase() + "/login?error=" + encode("统一身份登录失败，请稍后重试"));
        }
    }

    /** 前端用一次性 ticket 换取令牌，调用成功后 ticket 立即失效 */
    @PostMapping("/exchange")
    public Result<LoginResponse> exchange(@RequestBody Map<String, String> body) {
        String ticket = body.get("ticket");
        if (ticket == null || ticket.isBlank()) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "缺少登录票据");
        }
        String key = TICKET_PREFIX + ticket.trim();
        String json = redis.opsForValue().get(key);
        if (json == null) {
            throw new BusinessException(ErrorCode.UNAUTHORIZED, "登录票据已失效，请重新登录");
        }
        redis.delete(key);
        try {
            return Result.ok(mapper.readValue(json, LoginResponse.class));
        } catch (Exception ex) {
            throw new BusinessException(ErrorCode.INTERNAL_ERROR, "登录票据无法解析，请重新登录");
        }
    }

    /**
     * App 单点登录：客户端把统一身份会话 Cookie 交来，服务端向身份中心确认后直接签发控制面令牌。
     *
     * <p>浏览器预览经同源代理时 Cookie 会自动带上，请求体可以为空；原生端由客户端手动回带，
     * 放在请求体 {@code cookie} 字段里。服务端只把该 Cookie 用于一次会话校验，不做存储。</p>
     */
    @PostMapping("/session")
    public Result<LoginResponse> session(@RequestBody(required = false) Map<String, String> body,
                                        HttpServletRequest request) {
        String cookie = request.getHeader("Cookie");
        if ((cookie == null || cookie.isBlank()) && body != null) {
            cookie = body.get("cookie");
        }
        if (cookie == null || cookie.isBlank()) {
            throw new BusinessException(ErrorCode.UNAUTHORIZED, "缺少统一身份会话，请先登录");
        }

        Map<String, Object> session = fetchSsoSession(cookie);
        if (!Boolean.TRUE.equals(session.get("loggedIn"))) {
            throw new BusinessException(ErrorCode.UNAUTHORIZED, "统一身份未登录或会话已过期");
        }

        Object rawUser = session.get("user");
        if (!(rawUser instanceof Map<?, ?> user)) {
            throw new BusinessException(ErrorCode.UNAUTHORIZED, "统一身份未返回账号信息");
        }

        User local = userService.syncSso(properties.issuer(),
                text(user.get("id")),
                text(user.get("username")),
                text(user.get("nickname")),
                text(user.get("email")),
                text(user.get("avatarUrl")),
                text(user.get("role")));

        String deviceId = body == null ? null : body.get("deviceId");
        return Result.ok(authService.ssoLogin(local, deviceId, request));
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
            HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() != 200) {
                throw new BusinessException(ErrorCode.UNAUTHORIZED, "统一身份会话校验失败");
            }
            return mapper.readValue(response.body(), new TypeReference<Map<String, Object>>() {});
        } catch (BusinessException ex) {
            throw ex;
        } catch (Exception ex) {
            log.warn("校验统一身份会话失败: {}", ex.getMessage());
            throw new BusinessException(ErrorCode.AGENT_UNAVAILABLE, "统一身份服务暂不可用");
        }
    }

    private String text(Object value) {
        return value == null ? null : String.valueOf(value);
    }

    /** 单点登出：由前端在清理本地会话后跳转 */
    @GetMapping("/logout")
    public void logout(@RequestParam(required = false) String redirect, HttpServletResponse response) throws IOException {
        try {
            response.sendRedirect(oidc.logoutUrl(redirect));
        } catch (BusinessException ex) {
            response.sendRedirect(properties.frontendBase() + "/login");
        }
    }

    /** 前端据此决定是否展示统一身份入口 */
    @GetMapping("/status")
    public Result<Map<String, Object>> status() {
        return Result.ok(Map.of("enabled", properties.enabled(), "issuer", properties.issuer()));
    }

    /**
     * 静默探测失败后的落点：回到登录页并保留原始去向，同时带上标记让前端本次会话不再重试，避免死循环。
     */
    private String silentFallback(String redirectAfter) {
        return properties.frontendBase() + "/login?silent=1&redirect=" + encode(safeRedirect(redirectAfter));
    }

    /**
     * 只接受站内相对路径，防止登录跳转变成开放重定向。
     */
    private String safeRedirect(String redirect) {
        if (redirect == null || redirect.isBlank()) {
            return "/";
        }
        String value = redirect.trim();
        if (!value.startsWith("/") || value.startsWith("//")) {
            return "/";
        }
        return value;
    }

    private String encode(String value) {
        return URLEncoder.encode(value == null ? "" : value, StandardCharsets.UTF_8);
    }
}
