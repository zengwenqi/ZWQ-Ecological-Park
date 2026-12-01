package com.agenthub.auth.security;

import com.agenthub.auth.service.AuthTokenStore;
import com.agenthub.auth.service.PersonalAccessTokenService;
import com.agenthub.common.error.BusinessException;
import com.agenthub.common.error.ErrorCode;
import com.agenthub.common.ratelimit.RateLimitService;
import com.agenthub.config.SecurityResponseWriter;
import com.agenthub.user.entity.User;
import com.agenthub.user.service.UserService;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.authentication.WebAuthenticationDetailsSource;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.time.Instant;
import java.util.List;
import java.util.Locale;

/**
 * Access Token 认证过滤器。
 *
 * <p>支持两种 Bearer 令牌：JWT Access Token 与 {@code agt_pat_} 前缀的个人访问令牌。
 * 令牌无效或过期时不在此处直接返回，交给 Security 的 EntryPoint 统一输出 10002，
 * 这样公开接口即使携带过期令牌仍可访问；仅令牌类型错误与账号禁用在此立即拒绝。</p>
 */
@Component
public class JwtAuthFilter extends OncePerRequestFilter {

    private static final String BEARER_PREFIX = "Bearer ";

    /** 令牌级限流的分类前缀，与全局限流分开计数 */
    private static final String TOKEN_RATE_CATEGORY = "pat";

    private final JwtService jwtService;
    private final UserService userService;
    private final AuthTokenStore tokenStore;
    private final PersonalAccessTokenService personalAccessTokenService;
    private final RateLimitService rateLimitService;
    private final SecurityResponseWriter responseWriter;

    public JwtAuthFilter(JwtService jwtService,
                         UserService userService,
                         AuthTokenStore tokenStore,
                         PersonalAccessTokenService personalAccessTokenService,
                         RateLimitService rateLimitService,
                         SecurityResponseWriter responseWriter) {
        this.jwtService = jwtService;
        this.userService = userService;
        this.tokenStore = tokenStore;
        this.personalAccessTokenService = personalAccessTokenService;
        this.rateLimitService = rateLimitService;
        this.responseWriter = responseWriter;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request,
                                    HttpServletResponse response,
                                    FilterChain filterChain) throws ServletException, IOException {
        String token = resolveToken(request);
        if (token == null) {
            filterChain.doFilter(request, response);
            return;
        }

        if (token.startsWith(PersonalAccessTokenService.TOKEN_PREFIX)) {
            handlePersonalToken(request, response, filterChain, token);
            return;
        }

        try {
            JwtService.TokenPayload payload = jwtService.parseAccessToken(token);
            if (!tokenStore.isAccessTokenBlacklisted(payload.jti())) {
                User user = userService.findById(payload.userId());
                if (user == null) {
                    filterChain.doFilter(request, response);
                    return;
                }
                if (user.getStatus() != null && user.getStatus() == UserService.STATUS_DISABLED) {
                    // 禁用账号携带旧令牌时直接拒绝：401 触发前端清理会话，避免继续访问业务接口
                    responseWriter.write(response, HttpStatus.UNAUTHORIZED,
                            ErrorCode.ACCOUNT_DISABLED, "账号已被禁用，请联系管理员");
                    return;
                }
                // 单会话互踢：令牌中的 sid 与 Redis 当前会话不一致，说明已在别处登录
                String currentSid = tokenStore.currentSessionId(payload.userId(), payload.deviceType());
                if (!payload.sessionId().equals(currentSid)) {
                    responseWriter.write(response, HttpStatus.UNAUTHORIZED,
                            ErrorCode.SESSION_SUPERSEDED, "您的账号已在其他设备登录");
                    return;
                }
                authenticate(request, user, payload.jti(), payload.expiresAt(), payload.sessionId(), payload.deviceType());
            }
        } catch (BusinessException ex) {
            if (ex.getErrorCode() == ErrorCode.TOKEN_TYPE_MISMATCH) {
                responseWriter.write(response, HttpStatus.UNAUTHORIZED, ErrorCode.TOKEN_TYPE_MISMATCH);
                return;
            }
            SecurityContextHolder.clearContext();
        }

        filterChain.doFilter(request, response);
    }

    /**
     * 个人访问令牌认证：无效、过期或账号禁用时直接输出 401；
     * 权限范围不足输出 403；通过后继续链路并记录调用审计。
     */
    private void handlePersonalToken(HttpServletRequest request,
                                     HttpServletResponse response,
                                     FilterChain filterChain,
                                     String token) throws ServletException, IOException {
        PersonalAccessTokenService.Authenticated authenticated = personalAccessTokenService.authenticate(token);
        User user = authenticated == null ? null : userService.findById(authenticated.userId());
        if (user == null) {
            responseWriter.write(response, HttpStatus.UNAUTHORIZED,
                    ErrorCode.ACCESS_TOKEN_INVALID, "访问令牌无效或已过期，请重新创建");
            return;
        }
        if (user.getStatus() != null && user.getStatus() == UserService.STATUS_DISABLED) {
            responseWriter.write(response, HttpStatus.UNAUTHORIZED,
                    ErrorCode.ACCOUNT_DISABLED, "账号已被禁用，请联系管理员");
            return;
        }

        String requiredScope = isReadMethod(request.getMethod())
                ? PersonalAccessTokenService.SCOPE_READ
                : PersonalAccessTokenService.SCOPE_WRITE;
        if (!authenticated.hasScope(requiredScope)) {
            personalAccessTokenService.recordUsage(authenticated.tokenId(), authenticated.userId(),
                    request.getMethod(), request.getRequestURI(), HttpStatus.FORBIDDEN.value());
            responseWriter.write(response, HttpStatus.FORBIDDEN, ErrorCode.ACCESS_TOKEN_SCOPE_DENIED,
                    "该访问令牌仅有 " + String.join("/", authenticated.scopes()) + " 权限，无法执行此操作");
            return;
        }

        // IP 白名单：仅使用对端地址，不信任可伪造的转发头
        if (!IpMatcher.matches(request.getRemoteAddr(), authenticated.allowedCidrs())) {
            personalAccessTokenService.recordUsage(authenticated.tokenId(), authenticated.userId(),
                    request.getMethod(), request.getRequestURI(), HttpStatus.FORBIDDEN.value());
            responseWriter.write(response, HttpStatus.FORBIDDEN, ErrorCode.ACCESS_TOKEN_IP_DENIED,
                    "该访问令牌仅允许 " + String.join(",", authenticated.allowedCidrs()) + " 访问");
            return;
        }

        // 令牌级每分钟限流：0 表示不限
        if (authenticated.rateLimitPerMin() > 0) {
            RateLimitService.Decision decision = rateLimitService.hit(TOKEN_RATE_CATEGORY,
                    authenticated.tokenId(), authenticated.rateLimitPerMin());
            if (!decision.allowed()) {
                personalAccessTokenService.recordUsage(authenticated.tokenId(), authenticated.userId(),
                        request.getMethod(), request.getRequestURI(), HttpStatus.TOO_MANY_REQUESTS.value());
                response.setHeader(HttpHeaders.RETRY_AFTER, String.valueOf(decision.retryAfterSeconds()));
                responseWriter.write(response, HttpStatus.TOO_MANY_REQUESTS, ErrorCode.ACCESS_TOKEN_RATE_LIMITED,
                        "该访问令牌每分钟最多 " + decision.limit() + " 次请求，请稍后重试");
                return;
            }
            response.setHeader("X-RateLimit-Limit", String.valueOf(decision.limit()));
            response.setHeader("X-RateLimit-Remaining", String.valueOf(decision.remaining()));
        }

        authenticate(request, user, authenticated.tokenId(), null, null, null);
        try {
            filterChain.doFilter(request, response);
        } finally {
            personalAccessTokenService.recordUsage(authenticated.tokenId(), authenticated.userId(),
                    request.getMethod(), request.getRequestURI(), response.getStatus());
        }
    }

    /** 安全方法判定：GET/HEAD/OPTIONS 只需 read 权限。 */
    private boolean isReadMethod(String method) {
        return "GET".equalsIgnoreCase(method) || "HEAD".equalsIgnoreCase(method) || "OPTIONS".equalsIgnoreCase(method);
    }

    /** {@code sessionId}/{@code deviceType} 仅 JWT 登录携带，个人访问令牌传 {@code null} 不参与会话清理 */
    private void authenticate(HttpServletRequest request, User user, String jti, Instant expiresAt,
                              String sessionId, String deviceType) {
        String role = userService.roleCodeOf(user);
        AuthPrincipal principal = new AuthPrincipal(user.getId(), user.getUsername(), role, jti, expiresAt,
                sessionId, deviceType);
        UsernamePasswordAuthenticationToken authentication = new UsernamePasswordAuthenticationToken(
                principal, null, List.of(new SimpleGrantedAuthority("ROLE_" + role.toUpperCase(Locale.ROOT))));
        authentication.setDetails(new WebAuthenticationDetailsSource().buildDetails(request));
        SecurityContextHolder.getContext().setAuthentication(authentication);
    }

    private String resolveToken(HttpServletRequest request) {
        String header = request.getHeader(HttpHeaders.AUTHORIZATION);
        if (header == null || !header.startsWith(BEARER_PREFIX)) {
            return null;
        }
        String token = header.substring(BEARER_PREFIX.length()).trim();
        return token.isEmpty() ? null : token;
    }
}
