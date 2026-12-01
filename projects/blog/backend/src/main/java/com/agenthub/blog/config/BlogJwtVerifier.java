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
 * 博客自有令牌的验签器。
 *
 * <p>统一身份上线后，登录态不再复用身份中心的 access token：
 * OIDC 回调确认「你是谁」之后，博客用自己的密钥签发会话令牌，
 * 站点之间因此没有共享对称密钥的耦合。</p>
 */
@Component
public class BlogJwtVerifier {

    public static final String TYPE_ACCESS = "access";
    public static final String TYPE_REFRESH = "refresh";

    private static final String CLAIM_TOKEN_TYPE = "tokenType";
    private static final String CLAIM_USERNAME = "username";
    private static final String CLAIM_ROLE = "role";
    private static final String ROLE_ADMIN = "admin";
    private static final String BEARER_PREFIX = "bearer ";

    /** 通过校验的管理员身份 */
    public record AdminPrincipal(Long userId, String username, String role, Instant expiresAt) {
    }

    /** 通过校验的任意角色身份 */
    public record Principal(Long userId, String username, String role, Instant expiresAt) {
        public boolean admin() {
            return ROLE_ADMIN.equals(role);
        }
    }

    private final SecretKey key;
    private final String issuer;

    public BlogJwtVerifier(@Value("${blog.jwt.secret}") String secret,
                           @Value("${blog.jwt.issuer:agenthub-blog}") String issuer) {
        byte[] secretBytes = secret.getBytes(StandardCharsets.UTF_8);
        if (secretBytes.length < 32) {
            throw new IllegalStateException("blog.jwt.secret 至少需要 32 字节，当前为 " + secretBytes.length);
        }
        this.key = Keys.hmacShaKeyFor(secretBytes);
        this.issuer = issuer;
    }

    public AdminPrincipal verifyAccess(String authorization) {
        Principal principal = verifyAnyRole(authorization);
        if (!principal.admin()) {
            throw new ForbiddenException("当前账号不是管理员，无法进入站长审核");
        }
        return new AdminPrincipal(principal.userId(), principal.username(), principal.role(), principal.expiresAt());
    }

    public Principal verifyAnyRole(String authorization) {
        String token = extractBearer(authorization);
        if (token == null) {
            throw new UnauthorizedException("请先登录");
        }
        Claims claims = parse(token);
        if (!TYPE_ACCESS.equals(claims.get(CLAIM_TOKEN_TYPE, String.class))) {
            throw new UnauthorizedException("令牌类型不正确，请重新登录");
        }
        Long userId = parseId(claims.getSubject());
        if (userId == null) {
            throw new UnauthorizedException("令牌主体无效，请重新登录");
        }
        return new Principal(userId,
                claims.get(CLAIM_USERNAME, String.class),
                claims.get(CLAIM_ROLE, String.class),
                claims.getExpiration().toInstant());
    }

    /** 只确认 refresh token 的签名、issuer 与类型，是否仍可用由 Redis 白名单判定 */
    public Principal verifyRefresh(String refreshToken) {
        if (refreshToken == null || refreshToken.isBlank()) {
            throw new UnauthorizedException("登录已过期，请重新登录");
        }
        Claims claims = parse(refreshToken.trim());
        if (!TYPE_REFRESH.equals(claims.get(CLAIM_TOKEN_TYPE, String.class))) {
            throw new UnauthorizedException("刷新令牌无效，请重新登录");
        }
        Long userId = parseId(claims.getSubject());
        if (userId == null) {
            throw new UnauthorizedException("刷新令牌主体无效，请重新登录");
        }
        return new Principal(userId,
                claims.get(CLAIM_USERNAME, String.class),
                claims.get(CLAIM_ROLE, String.class),
                claims.getExpiration().toInstant());
    }

    public String jti(String token) {
        try {
            return Jwts.parser().verifyWith(key).requireIssuer(issuer).build()
                    .parseSignedClaims(token).getPayload().getId();
        } catch (JwtException | IllegalArgumentException ex) {
            return null;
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
            throw new UnauthorizedException("登录已过期，请重新登录");
        } catch (JwtException | IllegalArgumentException ex) {
            throw new UnauthorizedException("令牌无效，请重新登录");
        }
    }

    private Long parseId(String subject) {
        if (subject == null || subject.isBlank()) {
            return null;
        }
        try {
            return Long.valueOf(subject.trim());
        } catch (NumberFormatException ex) {
            return null;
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
