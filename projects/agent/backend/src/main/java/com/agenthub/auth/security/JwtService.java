package com.agenthub.auth.security;

import com.agenthub.common.error.BusinessException;
import com.agenthub.common.error.ErrorCode;
import com.agenthub.common.util.Ulid;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.JwtException;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import javax.crypto.SecretKey;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Date;

/**
 * JWT 签发与校验（HS256）。
 *
 * <p>Access Token 携带用户标识、用户名、角色与 jti；Refresh Token 仅携带用户标识与 jti，
 * 实际有效性由 Redis 白名单控制（见 {@code AuthTokenStore}）。</p>
 */
@Service
public class JwtService {

    public static final String TYPE_ACCESS = "access";
    public static final String TYPE_REFRESH = "refresh";

    private static final String CLAIM_TOKEN_TYPE = "tokenType";
    private static final String CLAIM_USERNAME = "username";
    private static final String CLAIM_ROLE = "role";
    private static final String CLAIM_SESSION_ID = "sid";
    private static final String CLAIM_DEVICE_TYPE = "dv";

    private final SecretKey key;
    private final String issuer;

    public JwtService(@Value("${agenthub.jwt.secret}") String secret,
                      @Value("${agenthub.jwt.issuer}") String issuer) {
        byte[] secretBytes = secret.getBytes(StandardCharsets.UTF_8);
        if (secretBytes.length < 32) {
            throw new IllegalStateException("JWT_SECRET 至少需要 32 字节，当前为 " + secretBytes.length);
        }
        this.key = Keys.hmacShaKeyFor(secretBytes);
        this.issuer = issuer;
    }

    public record IssuedToken(String token, String jti, Instant expiresAt) {
    }

    public record TokenPayload(String userId, String username, String role, String jti, Instant expiresAt,
                              String sessionId, String deviceType) {
    }

    public IssuedToken issueAccessToken(String userId, String username, String role, Duration ttl,
                                         String sessionId, String deviceType) {
        Instant now = Instant.now();
        Instant expiresAt = now.plus(ttl);
        String jti = Ulid.generate();
        String token = Jwts.builder()
                .issuer(issuer)
                .subject(userId)
                .id(jti)
                .issuedAt(Date.from(now))
                .expiration(Date.from(expiresAt))
                .claim(CLAIM_USERNAME, username)
                .claim(CLAIM_ROLE, role)
                .claim(CLAIM_TOKEN_TYPE, TYPE_ACCESS)
                .claim(CLAIM_SESSION_ID, sessionId)
                .claim(CLAIM_DEVICE_TYPE, deviceType)
                .signWith(key)
                .compact();
        return new IssuedToken(token, jti, expiresAt);
    }

    public IssuedToken issueRefreshToken(String userId, Duration ttl, String sessionId, String deviceType) {
        Instant now = Instant.now();
        Instant expiresAt = now.plus(ttl);
        String jti = Ulid.generate();
        String token = Jwts.builder()
                .issuer(issuer)
                .subject(userId)
                .id(jti)
                .issuedAt(Date.from(now))
                .expiration(Date.from(expiresAt))
                .claim(CLAIM_TOKEN_TYPE, TYPE_REFRESH)
                .claim(CLAIM_SESSION_ID, sessionId)
                .claim(CLAIM_DEVICE_TYPE, deviceType)
                .signWith(key)
                .compact();
        return new IssuedToken(token, jti, expiresAt);
    }

    /**
     * 校验 Access Token。过期或签名错误统一映射为 10002。
     */
    public TokenPayload parseAccessToken(String token) {
        return parse(token, TYPE_ACCESS, ErrorCode.UNAUTHORIZED);
    }

    /**
     * 校验 Refresh Token。过期或签名错误统一映射为 10006。
     */
    public TokenPayload parseRefreshToken(String token) {
        return parse(token, TYPE_REFRESH, ErrorCode.REFRESH_TOKEN_INVALID);
    }

    private TokenPayload parse(String token, String expectedType, ErrorCode invalidCode) {
        try {
            Claims claims = Jwts.parser()
                    .verifyWith(key)
                    .requireIssuer(issuer)
                    .build()
                    .parseSignedClaims(token)
                    .getPayload();

            String tokenType = claims.get(CLAIM_TOKEN_TYPE, String.class);
            if (!expectedType.equals(tokenType)) {
                throw new BusinessException(ErrorCode.TOKEN_TYPE_MISMATCH);
            }
            String userId = claims.getSubject();
            if (userId == null || claims.getId() == null || claims.getExpiration() == null) {
                throw new BusinessException(invalidCode);
            }
            return new TokenPayload(
                    userId,
                    claims.get(CLAIM_USERNAME, String.class),
                    claims.get(CLAIM_ROLE, String.class),
                    claims.getId(),
                    claims.getExpiration().toInstant(),
                    claims.get(CLAIM_SESSION_ID, String.class),
                    claims.get(CLAIM_DEVICE_TYPE, String.class));
        } catch (BusinessException ex) {
            throw ex;
        } catch (JwtException | IllegalArgumentException ex) {
            throw new BusinessException(invalidCode);
        }
    }
}
