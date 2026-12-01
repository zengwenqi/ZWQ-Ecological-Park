package com.agenthub.blog.config;

import com.agenthub.blog.common.error.ForbiddenException;
import com.agenthub.blog.common.error.UnauthorizedException;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.ExpiredJwtException;
import io.jsonwebtoken.JwtException;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import javax.crypto.SecretKey;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Agent JWT 验签器：blog 与 Agent 共享 JWT_SECRET，只校验不签发。
 *
 * <p>Access Token 需满足：签名正确、issuer 为 agenthub、未过期、tokenType=access、role=admin。
 * Refresh Token 只用于确认来源合法，真正的有效性由 Agent 的 Redis 白名单判定。</p>
 */
@Component
public class AgentJwtVerifier {

    public static final String TYPE_ACCESS = "access";
    public static final String TYPE_REFRESH = "refresh";

    private static final String CLAIM_TOKEN_TYPE = "tokenType";
    private static final String CLAIM_USERNAME = "username";
    private static final String CLAIM_ROLE = "role";
    private static final String ROLE_ADMIN = "admin";
    private static final String BEARER_PREFIX = "bearer ";

    /** 通过校验的管理员身份，仅暴露审核面板需要的最少字段 */
    public record AdminPrincipal(String userId, String username, String role, Instant expiresAt) {
    }

    /** 通过校验的任意角色身份：普通用户与站长都能解析出来 */
    public record Principal(String userId, String username, String role, Instant expiresAt) {
        public boolean admin() {
            return ROLE_ADMIN.equals(role);
        }
    }

    private final SecretKey key;
    private final String issuer;

    public AgentJwtVerifier(@Value("${agenthub.jwt.secret}") String secret,
                            @Value("${agenthub.jwt.issuer:agenthub}") String issuer) {
        byte[] secretBytes = secret.getBytes(StandardCharsets.UTF_8);
        if (secretBytes.length < 32) {
            throw new IllegalStateException("JWT_SECRET 至少需要 32 字节，当前为 " + secretBytes.length
                    + "，请与 Agent 服务保持一致");
        }
        this.key = Keys.hmacShaKeyFor(secretBytes);
        this.issuer = issuer;
    }

    /**
     * 校验 Authorization 头中的 Access Token，并要求 role=admin。
     */
    public AdminPrincipal verifyAccess(String authorization) {
        String token = extractBearer(authorization);
        if (token == null) {
            throw new UnauthorizedException("请先登录");
        }
        Claims claims = parse(token);
        if (!TYPE_ACCESS.equals(claims.get(CLAIM_TOKEN_TYPE, String.class))) {
            throw new UnauthorizedException("令牌类型不正确，请使用 Agent 的 access token");
        }
        String role = claims.get(CLAIM_ROLE, String.class);
        if (!ROLE_ADMIN.equals(role)) {
            throw new ForbiddenException("当前 Agent 账号不是管理员，无法进入站长审核");
        }
        return new AdminPrincipal(
                claims.getSubject(),
                claims.get(CLAIM_USERNAME, String.class),
                role,
                claims.getExpiration().toInstant());
    }

    /**
     * 校验 Access Token 并返回任意角色身份，不要求 role=admin。
     */
    public Principal verifyAnyRole(String authorization) {
        String token = extractBearer(authorization);
        if (token == null) {
            throw new UnauthorizedException("请先登录");
        }
        Claims claims = parse(token);
        if (!TYPE_ACCESS.equals(claims.get(CLAIM_TOKEN_TYPE, String.class))) {
            throw new UnauthorizedException("令牌类型不正确，请使用 Agent 的 access token");
        }
        return new Principal(
                claims.getSubject(),
                claims.get(CLAIM_USERNAME, String.class),
                claims.get(CLAIM_ROLE, String.class),
                claims.getExpiration().toInstant());
    }

    /**
     * 只确认 Refresh Token 的签名、issuer 与类型，是否仍可用由 Agent 判定。
     */
    public void verifyRefresh(String refreshToken) {
        if (refreshToken == null || refreshToken.isBlank()) {
            throw new UnauthorizedException("请粘贴 Agent 的 refresh token 或 access token");
        }
        Claims claims = parse(refreshToken.trim());
        if (!TYPE_REFRESH.equals(claims.get(CLAIM_TOKEN_TYPE, String.class))) {
            throw new UnauthorizedException("这不是 refresh token，请粘贴 Agent 会话中的 agenthub.rt");
        }
    }

    private Claims parse(String token) {
        try {
            return Jwts.parser()
                    .verifyWith(key)
                    .requireIssuer(issuer)
                    .build()
                    .parseSignedClaims(token)
                    .getPayload();
        } catch (ExpiredJwtException ex) {
            throw new UnauthorizedException("登录已过期，请重新登录 Agent 后粘贴新令牌");
        } catch (JwtException | IllegalArgumentException ex) {
            throw new UnauthorizedException("令牌无效，请确认 JWT_SECRET 与 Agent 服务一致");
        }
    }

    private String extractBearer(String authorization) {
        if (authorization == null) {
            return null;
        }
        String value = authorization.trim();
        if (value.length() <= BEARER_PREFIX.length()
                || !value.regionMatches(true, 0, BEARER_PREFIX, 0, BEARER_PREFIX.length())) {
            return null;
        }
        String token = value.substring(BEARER_PREFIX.length()).trim();
        return token.isEmpty() ? null : token;
    }
}
