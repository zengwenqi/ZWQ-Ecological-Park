package com.agenthub.sso.oidc;

import com.agenthub.sso.common.Crypto;
import com.agenthub.sso.user.SsoUser;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.JwtException;
import io.jsonwebtoken.Jwts;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.Instant;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 令牌签发与校验。
 *
 * <p>access_token 与 id_token 都用 RS256：RP 只靠 JWKS 公钥就能验证，
 * 不需要在站点之间分发对称密钥；refresh_token 同样自包含，但额外受 Redis 白名单约束，
 * 登出或轮换后立即失效。</p>
 */
@Service
public class SsoTokenService {

    public static final String USE_ACCESS = "access";
    public static final String USE_REFRESH = "refresh";

    private final OidcProperties properties;
    private final OidcKeyService keyService;
    private final ObjectMapper mapper;

    public SsoTokenService(OidcProperties properties, OidcKeyService keyService, ObjectMapper mapper) {
        this.properties = properties;
        this.keyService = keyService;
        this.mapper = mapper;
    }

    public record Issued(String token, String jti, Instant expiresAt) {
    }

    public record RefreshPayload(String userId, String sid, String jti, Instant expiresAt) {
    }

    public Issued accessToken(SsoUser user, String sid, String scope) {
        Instant now = Instant.now();
        Instant expiresAt = now.plus(properties.accessTokenTtl());
        String jti = Crypto.randomToken();
        Map<String, Object> claims = new LinkedHashMap<>();
        claims.put("scope", scope);
        claims.put("token_use", USE_ACCESS);
        claims.put("username", user.getUsername());
        claims.put("name", user.displayName());
        claims.put("role", user.getRole());
        claims.put("sid", sid);
        String token = Jwts.builder()
                .issuer(properties.issuer())
                .subject(user.getId())
                .id(jti)
                .audience().add("agenthub").and()
                .issuedAt(Date.from(now))
                .expiration(Date.from(expiresAt))
                .claims(claims)
                .header().keyId(keyService.kid()).and()
                .signWith(keyService.material().privateKey(), Jwts.SIG.RS256)
                .compact();
        return new Issued(token, jti, expiresAt);
    }

    public Issued refreshToken(SsoUser user, String sid, boolean rememberMe) {
        Instant now = Instant.now();
        Duration ttl = rememberMe ? Duration.ofDays(7) : Duration.ofHours(12);
        Instant expiresAt = now.plus(ttl);
        String jti = Crypto.randomToken();
        String token = Jwts.builder()
                .issuer(properties.issuer())
                .subject(user.getId())
                .id(jti)
                .issuedAt(Date.from(now))
                .expiration(Date.from(expiresAt))
                .claim("token_use", USE_REFRESH)
                .claim("sid", sid)
                .header().keyId(keyService.kid()).and()
                .signWith(keyService.material().privateKey(), Jwts.SIG.RS256)
                .compact();
        return new Issued(token, jti, expiresAt);
    }

    /** id_token：RP 用它确认「这次登录的是谁」，不承担接口鉴权职责 */
    public String idToken(ClientRegistry.Client client, SsoUser user, String sid, long authTime,
                          String nonce, String scope) {
        Instant now = Instant.now();
        Map<String, Object> claims = new LinkedHashMap<>();
        claims.put("auth_time", authTime);
        claims.put("azp", client.clientId());
        claims.put("sid", sid);
        claims.put("preferred_username", user.getUsername());
        claims.put("name", user.displayName());
        claims.put("role", user.getRole());
        if (user.getEmail() != null && !user.getEmail().isBlank()) {
            claims.put("email", user.getEmail());
            claims.put("email_verified", true);
        }
        if (user.getAvatarUrl() != null && !user.getAvatarUrl().isBlank()) {
            claims.put("picture", user.getAvatarUrl());
        }
        if (nonce != null && !nonce.isBlank()) {
            claims.put("nonce", nonce);
        }
        if (scope != null && scope.contains("profile")) {
            claims.put("updated_at", user.getUpdatedAt() == null ? null
                    : user.getUpdatedAt().toInstant(java.time.ZoneOffset.UTC).getEpochSecond());
        }
        return Jwts.builder()
                .issuer(properties.issuer())
                .subject(user.getId())
                .audience().add(client.clientId()).and()
                .issuedAt(Date.from(now))
                .expiration(Date.from(now.plus(properties.idTokenTtl())))
                .claims(claims)
                .header().keyId(keyService.kid()).and()
                .signWith(keyService.material().privateKey(), Jwts.SIG.RS256)
                .compact();
    }

    /** userinfo 只接受本站签发的 access_token */
    public Claims verifyAccess(String token) {
        Claims claims = parse(token);
        if (!USE_ACCESS.equals(claims.get("token_use", String.class))) {
            throw new IllegalArgumentException("令牌类型不正确");
        }
        return claims;
    }

    public RefreshPayload verifyRefresh(String token) {
        Claims claims = parse(token);
        if (!USE_REFRESH.equals(claims.get("token_use", String.class))) {
            throw new IllegalArgumentException("令牌类型不正确");
        }
        return new RefreshPayload(claims.getSubject(), claims.get("sid", String.class),
                claims.getId(), claims.getExpiration().toInstant());
    }

    private Claims parse(String token) {
        try {
            return Jwts.parser()
                    .verifyWith(keyService.material().publicKey())
                    .requireIssuer(properties.issuer())
                    .build()
                    .parseSignedClaims(token)
                    .getPayload();
        } catch (JwtException | IllegalArgumentException ex) {
            throw new IllegalArgumentException("令牌无效或已过期", ex);
        }
    }

    public Map<String, Object> toJson(Object value) {
        return mapper.convertValue(value, new com.fasterxml.jackson.core.type.TypeReference<>() {
        });
    }
}
