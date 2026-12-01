package com.agenthub.auth.service;

import com.agenthub.auth.dto.CreateAccessTokenRequest;
import com.agenthub.auth.entity.AccessTokenUsage;
import com.agenthub.auth.entity.PersonalAccessToken;
import com.agenthub.auth.mapper.AccessTokenUsageMapper;
import com.agenthub.auth.mapper.PersonalAccessTokenMapper;
import com.agenthub.auth.security.IpMatcher;
import com.agenthub.auth.vo.AccessTokenUsageVO;
import com.agenthub.auth.vo.AccessTokenVO;
import com.agenthub.auth.vo.CreatedAccessTokenVO;
import com.agenthub.common.error.BusinessException;
import com.agenthub.common.error.ErrorCode;
import com.agenthub.common.util.Ulid;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;

/**
 * 个人访问令牌：创建、列表、吊销、调用审计与 Bearer 鉴权，契约见 05 §12.13。
 *
 * <p>明文形如 {@code agt_pat_xxx}，只在创建响应中出现一次；库内仅保存摘要，
 * 因此遗失后只能吊销重建。权限范围 read 仅允许 GET/HEAD/OPTIONS，write 允许写操作。</p>
 */
@Service
public class PersonalAccessTokenService {

    private static final Logger log = LoggerFactory.getLogger(PersonalAccessTokenService.class);

    public static final String TOKEN_PREFIX = "agt_pat_";

    public static final String SCOPE_READ = "read";
    public static final String SCOPE_WRITE = "write";
    public static final List<String> SUPPORTED_SCOPES = List.of(SCOPE_READ, SCOPE_WRITE);

    /** 单用户最多同时持有的有效令牌数量 */
    static final int MAX_ACTIVE_TOKENS = 10;

    /** 缺省每分钟请求上限 */
    static final int DEFAULT_RATE_LIMIT = 60;

    /** 每分钟请求上限的硬上限 */
    static final int MAX_RATE_LIMIT = 6000;

    private static final int USAGE_MAX = 100;

    private static final int SECRET_BYTES = 32;
    private static final int DISPLAY_SECRET_CHARS = 6;
    private static final Duration LAST_USED_THROTTLE = Duration.ofSeconds(60);

    private final PersonalAccessTokenMapper tokenMapper;
    private final AccessTokenUsageMapper usageMapper;
    private final SecureRandom random = new SecureRandom();

    public PersonalAccessTokenService(PersonalAccessTokenMapper tokenMapper,
                                      AccessTokenUsageMapper usageMapper) {
        this.tokenMapper = tokenMapper;
        this.usageMapper = usageMapper;
    }

    /**
     * 鉴权结果，{@code tokenId} 会作为 AuthPrincipal 的 jti 使用。
     */
    public record Authenticated(String tokenId, String userId, List<String> scopes,
                                List<String> allowedCidrs, int rateLimitPerMin) {

        /** 是否具备指定权限范围 */
        public boolean hasScope(String scope) {
            return scopes != null && scopes.contains(scope);
        }
    }

    public List<AccessTokenVO> list(String userId) {
        List<PersonalAccessToken> rows = tokenMapper.selectList(Wrappers.<PersonalAccessToken>lambdaQuery()
                .eq(PersonalAccessToken::getUserId, userId)
                .orderByDesc(PersonalAccessToken::getCreatedAt));
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        return rows.stream().map(token -> toVo(token, now)).toList();
    }

    public CreatedAccessTokenVO create(String userId, CreateAccessTokenRequest request) {
        String name = request.name() == null ? "" : request.name().trim();
        if (name.isEmpty()) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "令牌名称不能为空");
        }
        long active = tokenMapper.selectCount(Wrappers.<PersonalAccessToken>lambdaQuery()
                .eq(PersonalAccessToken::getUserId, userId));
        if (active >= MAX_ACTIVE_TOKENS) {
            throw new BusinessException(ErrorCode.ACCESS_TOKEN_LIMIT,
                    "最多同时持有 " + MAX_ACTIVE_TOKENS + " 个访问令牌，请先吊销不用的令牌");
        }

        List<String> scopes = normalizeScopes(request.scopes());
        List<String> allowedCidrs = normalizeCidrs(request.allowedCidrs());
        int rateLimitPerMin = request.rateLimitPerMin() == null ? DEFAULT_RATE_LIMIT : request.rateLimitPerMin();
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        Integer days = request.expiresInDays();
        LocalDateTime expiresAt = days != null && days > 0 ? now.plusDays(days) : null;

        String secret = randomSecret();
        String rawToken = TOKEN_PREFIX + secret;

        PersonalAccessToken token = new PersonalAccessToken();
        token.setId(Ulid.generate());
        token.setUserId(userId);
        token.setName(name);
        token.setTokenPrefix(TOKEN_PREFIX + secret.substring(0, DISPLAY_SECRET_CHARS));
        token.setTokenHash(sha256(rawToken));
        token.setScopes(String.join(",", scopes));
        token.setAllowedCidrs(allowedCidrs.isEmpty() ? null : String.join(",", allowedCidrs));
        token.setRateLimitPerMin(rateLimitPerMin);
        token.setExpiresAt(expiresAt);
        token.setCreatedAt(now);
        token.setDeleted(0);
        tokenMapper.insert(token);

        return new CreatedAccessTokenVO(token.getId(), token.getName(), token.getTokenPrefix(), scopes, allowedCidrs,
                rateLimitPerMin, rawToken, toEpochMillis(expiresAt), toEpochMillis(now));
    }

    /** 账号删除时吊销该用户全部个人访问令牌，返回实际吊销条数。 */
    public int revokeAll(String userId) {
        return tokenMapper.update(null, Wrappers.<PersonalAccessToken>lambdaUpdate()
                .set(PersonalAccessToken::getDeleted, 1)
                .eq(PersonalAccessToken::getUserId, userId));
    }

    public void revoke(String userId, String tokenId) {
        if (tokenId == null || tokenId.isBlank()) {
            throw new BusinessException(ErrorCode.ACCESS_TOKEN_NOT_FOUND);
        }
        PersonalAccessToken token = requireOwned(userId, tokenId);
        tokenMapper.update(null, Wrappers.<PersonalAccessToken>lambdaUpdate()
                .set(PersonalAccessToken::getDeleted, 1)
                .eq(PersonalAccessToken::getId, token.getId())
                .eq(PersonalAccessToken::getUserId, userId));
    }

    /** 令牌最近的调用记录，按时间倒序。 */
    public List<AccessTokenUsageVO> listUsage(String userId, String tokenId, int limit) {
        requireOwned(userId, tokenId);
        int size = Math.min(Math.max(1, limit), USAGE_MAX);
        return usageMapper.selectList(Wrappers.<AccessTokenUsage>lambdaQuery()
                        .eq(AccessTokenUsage::getTokenId, tokenId)
                        .eq(AccessTokenUsage::getUserId, userId)
                        .orderByDesc(AccessTokenUsage::getCreatedAt)
                        .last("LIMIT " + size))
                .stream()
                .map(row -> new AccessTokenUsageVO(row.getId(), row.getMethod(), row.getPath(),
                        row.getStatus() == null ? 0 : row.getStatus(), toEpochMillis(row.getCreatedAt())))
                .toList();
    }

    /** 记录一次令牌调用；审计失败不影响主请求。 */
    public void recordUsage(String tokenId, String userId, String method, String path, int status) {
        try {
            AccessTokenUsage usage = new AccessTokenUsage();
            usage.setId(Ulid.generate());
            usage.setTokenId(tokenId);
            usage.setUserId(userId);
            usage.setMethod(method);
            usage.setPath(trimPath(path));
            usage.setStatus(status);
            usage.setCreatedAt(LocalDateTime.now(ZoneOffset.UTC));
            usageMapper.insert(usage);
        } catch (RuntimeException ex) {
            log.warn("令牌调用记录写入失败 tokenId={} error={}", tokenId, ex.getMessage());
        }
    }

    /**
     * 校验明文令牌；无效、已吊销或已过期统一返回 {@code null}，由调用方决定响应。
     */
    public Authenticated authenticate(String rawToken) {
        if (rawToken == null || !rawToken.startsWith(TOKEN_PREFIX)) {
            return null;
        }
        PersonalAccessToken token = tokenMapper.selectOne(Wrappers.<PersonalAccessToken>lambdaQuery()
                .eq(PersonalAccessToken::getTokenHash, sha256(rawToken.trim()))
                .last("limit 1"));
        if (token == null) {
            return null;
        }
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        if (token.getExpiresAt() != null && !token.getExpiresAt().isAfter(now)) {
            return null;
        }
        touchLastUsed(token, now);
        return new Authenticated(token.getId(), token.getUserId(), parseScopes(token.getScopes()),
                parseCidrs(token.getAllowedCidrs()), normalizeRateLimit(token.getRateLimitPerMin()));
    }

    /** 最近使用时间按分钟节流写入，避免每个请求都产生一次 UPDATE。 */
    private void touchLastUsed(PersonalAccessToken token, LocalDateTime now) {
        if (token.getLastUsedAt() != null && token.getLastUsedAt().isAfter(now.minus(LAST_USED_THROTTLE))) {
            return;
        }
        tokenMapper.update(null, Wrappers.<PersonalAccessToken>lambdaUpdate()
                .set(PersonalAccessToken::getLastUsedAt, now)
                .eq(PersonalAccessToken::getId, token.getId()));
    }

    private PersonalAccessToken requireOwned(String userId, String tokenId) {
        if (tokenId == null || tokenId.isBlank()) {
            throw new BusinessException(ErrorCode.ACCESS_TOKEN_NOT_FOUND);
        }
        PersonalAccessToken token = tokenMapper.selectOne(Wrappers.<PersonalAccessToken>lambdaQuery()
                .eq(PersonalAccessToken::getId, tokenId)
                .eq(PersonalAccessToken::getUserId, userId));
        if (token == null) {
            throw new BusinessException(ErrorCode.ACCESS_TOKEN_NOT_FOUND);
        }
        return token;
    }

    /** 缺省授予全部权限；显式传入时只保留合法项，空集合按全量处理。 */
    private List<String> normalizeScopes(List<String> scopes) {
        if (scopes == null || scopes.isEmpty()) {
            return List.copyOf(SUPPORTED_SCOPES);
        }
        List<String> normalized = scopes.stream()
                .filter(scope -> scope != null && !scope.isBlank())
                .map(scope -> scope.trim().toLowerCase(Locale.ROOT))
                .distinct()
                .toList();
        for (String scope : normalized) {
            if (!SUPPORTED_SCOPES.contains(scope)) {
                throw new BusinessException(ErrorCode.BAD_REQUEST, "不支持的权限范围：" + scope);
            }
        }
        if (normalized.isEmpty()) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "权限范围不能为空");
        }
        return normalized;
    }

    private List<String> parseScopes(String raw) {
        if (raw == null || raw.isBlank()) {
            return List.copyOf(SUPPORTED_SCOPES);
        }
        return Arrays.stream(raw.split(","))
                .map(String::trim)
                .filter(scope -> !scope.isEmpty())
                .toList();
    }

    /** 白名单为空表示不限制；逐项校验 IPv4/CIDR/IPv6 格式。 */
    private List<String> normalizeCidrs(List<String> cidrs) {
        if (cidrs == null || cidrs.isEmpty()) {
            return List.of();
        }
        List<String> normalized = cidrs.stream()
                .filter(value -> value != null && !value.isBlank())
                .map(String::trim)
                .distinct()
                .toList();
        for (String cidr : normalized) {
            if (!IpMatcher.isValidRule(cidr)) {
                throw new BusinessException(ErrorCode.BAD_REQUEST, "IP 白名单格式不合法：" + cidr);
            }
        }
        return normalized;
    }

    private List<String> parseCidrs(String raw) {
        if (raw == null || raw.isBlank()) {
            return List.of();
        }
        return Arrays.stream(raw.split(","))
                .map(String::trim)
                .filter(value -> !value.isEmpty())
                .toList();
    }

    private int normalizeRateLimit(Integer value) {
        if (value == null) {
            return DEFAULT_RATE_LIMIT;
        }
        return Math.max(0, Math.min(value, MAX_RATE_LIMIT));
    }

    private String trimPath(String path) {
        if (path == null) {
            return "";
        }
        return path.length() <= 200 ? path : path.substring(0, 200);
    }

    private AccessTokenVO toVo(PersonalAccessToken token, LocalDateTime now) {
        boolean expired = token.getExpiresAt() != null && !token.getExpiresAt().isAfter(now);
        return new AccessTokenVO(token.getId(), token.getName(), token.getTokenPrefix(),
                parseScopes(token.getScopes()), parseCidrs(token.getAllowedCidrs()),
                normalizeRateLimit(token.getRateLimitPerMin()), toEpochMillis(token.getExpiresAt()),
                toEpochMillis(token.getLastUsedAt()), toEpochMillis(token.getCreatedAt()), expired);
    }

    private String randomSecret() {
        byte[] bytes = new byte[SECRET_BYTES];
        random.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    private String sha256(String value) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 不可用", ex);
        }
    }

    private Long toEpochMillis(LocalDateTime value) {
        return value == null ? null : value.toInstant(ZoneOffset.UTC).toEpochMilli();
    }
}
