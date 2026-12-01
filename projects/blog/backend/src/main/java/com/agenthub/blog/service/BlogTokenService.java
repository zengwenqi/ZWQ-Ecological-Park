package com.agenthub.blog.service;

import com.agenthub.blog.entity.BlogUser;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Date;
import java.util.UUID;
import javax.crypto.SecretKey;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

/**
 * 博客会话令牌签发。
 *
 * <p>access/refresh 都由博客自己签，身份中心只负责「是谁」。
 * refresh 额外登记 Redis 白名单，轮换后旧的立即失效，登出也能即时吊销。</p>
 */
@Service
public class BlogTokenService {

    private static final String REFRESH_PREFIX = "blog:auth:refresh:";

    private final SecretKey key;
    private final String issuer;
    private final Duration accessTtl;
    private final Duration refreshTtl;
    private final StringRedisTemplate redis;

    public BlogTokenService(@Value("${blog.jwt.secret}") String secret,
                            @Value("${blog.jwt.issuer:agenthub-blog}") String issuer,
                            @Value("${blog.jwt.access-ttl:30m}") Duration accessTtl,
                            @Value("${blog.jwt.refresh-ttl:7d}") Duration refreshTtl,
                            StringRedisTemplate redis) {
        byte[] bytes = secret.getBytes(StandardCharsets.UTF_8);
        if (bytes.length < 32) {
            throw new IllegalStateException("blog.jwt.secret 至少需要 32 字节");
        }
        this.key = Keys.hmacShaKeyFor(bytes);
        this.issuer = issuer;
        this.accessTtl = accessTtl;
        this.refreshTtl = refreshTtl;
        this.redis = redis;
    }

    public record Issued(String token, String jti, Instant expiresAt) {
    }

    public Issued accessToken(BlogUser user) {
        return issue(user, "access", accessTtl);
    }

    public Issued refreshToken(BlogUser user) {
        return issue(user, "refresh", refreshTtl);
    }

    public void remember(Issued refresh) {
        redis.opsForValue().set(REFRESH_PREFIX + refresh.jti(), "1", refreshTtl);
    }

    /** 取出并删除，保证刷新令牌只能用一次 */
    public boolean consumeRefresh(String jti) {
        if (jti == null || jti.isBlank()) {
            return false;
        }
        return Boolean.TRUE.equals(redis.delete(REFRESH_PREFIX + jti));
    }

    public void revokeRefresh(String jti) {
        if (jti != null && !jti.isBlank()) {
            redis.delete(REFRESH_PREFIX + jti);
        }
    }

    public long accessTtlSeconds() {
        return accessTtl.toSeconds();
    }

    private Issued issue(BlogUser user, String type, Duration ttl) {
        Instant now = Instant.now();
        Instant expiresAt = now.plus(ttl);
        String jti = UUID.randomUUID().toString().replace("-", "");
        String token = Jwts.builder()
                .issuer(issuer)
                .subject(String.valueOf(user.getId()))
                .id(jti)
                .issuedAt(Date.from(now))
                .expiration(Date.from(expiresAt))
                .claim("tokenType", type)
                .claim("username", user.getUsername())
                .claim("role", user.getRole())
                .signWith(key)
                .compact();
        return new Issued(token, jti, expiresAt);
    }
}
