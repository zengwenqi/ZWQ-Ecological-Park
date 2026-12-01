package com.agenthub.portal.auth;

import com.agenthub.portal.common.error.ApiException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigInteger;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.KeyFactory;
import java.security.MessageDigest;
import java.security.PublicKey;
import java.security.SecureRandom;
import java.security.Signature;
import java.security.spec.RSAPublicKeySpec;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

/**
 * 标准 OIDC 客户端：发现文档 → 授权码 + PKCE → 换令牌 → 验 id_token。
 *
 * <p>门户只保留身份字段与自己的会话，不保存 SSO 的 access / refresh token。</p>
 */
@Service
public class OidcClientService {

    private static final String STATE_PREFIX = "portal:oidc:state:";
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final Duration CACHE_TTL = Duration.ofMinutes(10);

    private final PortalOidcProperties properties;
    private final StringRedisTemplate redis;
    private final ObjectMapper mapper;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build();

    private volatile Discovery discovery;
    private volatile Instant discoveryAt = Instant.EPOCH;
    private volatile Map<String, PublicKey> jwks = Map.of();
    private volatile Instant jwksAt = Instant.EPOCH;

    public OidcClientService(PortalOidcProperties properties, StringRedisTemplate redis, ObjectMapper mapper) {
        this.properties = properties;
        this.redis = redis;
        this.mapper = mapper;
    }

    public record Discovery(String issuer, String authorizationEndpoint, String tokenEndpoint,
                            String jwksUri, String userinfoEndpoint, String endSessionEndpoint) {
    }

    public record PendingState(String verifier, String nonce, String redirectAfter) {
    }

    public record Tokens(String accessToken, String refreshToken, String idToken, String scope, long expiresIn) {
    }

    /** id_token 中门户需要的身份字段 */
    public record Identity(String sub, String username, String nickname, String avatar, String role) {
    }

    public record LoginResult(Identity identity, String redirectAfter) {
    }

    /** 生成授权地址：state / verifier / nonce 全部服务端保存，前端拿不到 */
    public String begin(String redirectAfter) {
        Discovery doc = discovery();
        String state = randomToken();
        String verifier = randomToken();
        String nonce = randomToken();
        try {
            redis.opsForValue().set(STATE_PREFIX + state,
                    mapper.writeValueAsString(new PendingState(verifier, nonce, redirectAfter)),
                    properties.stateTtl());
        } catch (Exception ex) {
            throw ApiException.serviceUnavailable(50302, "登录状态存储不可用，请稍后重试");
        }

        Map<String, String> params = new LinkedHashMap<>();
        params.put("response_type", "code");
        params.put("client_id", properties.clientId());
        params.put("redirect_uri", properties.redirectUri());
        params.put("scope", properties.scopes());
        params.put("state", state);
        params.put("nonce", nonce);
        params.put("code_challenge", s256(verifier));
        params.put("code_challenge_method", "S256");
        return doc.authorizationEndpoint() + "?" + query(params);
    }

    /** 只读取登录上下文，不消费 state；用于回调报错时决定回跳地址 */
    public PendingState pending(String state) {
        if (state == null || state.isBlank()) {
            return null;
        }
        String json;
        try {
            json = redis.opsForValue().get(STATE_PREFIX + state);
        } catch (Exception ex) {
            throw ApiException.serviceUnavailable(50302, "登录状态存储不可用，请稍后重试");
        }
        if (json == null) {
            return null;
        }
        try {
            return mapper.readValue(json, PendingState.class);
        } catch (Exception ex) {
            return null;
        }
    }

    public void dropState(String state) {
        if (state == null || state.isBlank()) {
            return;
        }
        try {
            redis.delete(STATE_PREFIX + state);
        } catch (Exception ex) {
            throw ApiException.serviceUnavailable(50302, "登录状态存储不可用，请稍后重试");
        }
    }

    /** 回调换令牌并校验 id_token */
    public LoginResult complete(String code, String state) {
        if (code == null || code.isBlank() || state == null || state.isBlank()) {
            throw ApiException.unauthorized("登录回调参数不完整，请重新登录");
        }
        String key = STATE_PREFIX + state;
        String json;
        try {
            json = redis.opsForValue().get(key);
        } catch (Exception ex) {
            throw ApiException.serviceUnavailable(50302, "登录状态存储不可用，请稍后重试");
        }
        if (json == null) {
            throw ApiException.unauthorized("登录状态已过期，请重新登录");
        }
        try {
            redis.delete(key);
        } catch (Exception ex) {
            throw ApiException.serviceUnavailable(50302, "登录状态存储不可用，请稍后重试");
        }

        PendingState pending;
        try {
            pending = mapper.readValue(json, PendingState.class);
        } catch (Exception ex) {
            throw ApiException.unauthorized("登录状态无法解析，请重新登录");
        }

        Discovery doc = discovery();
        Map<String, String> form = new LinkedHashMap<>();
        form.put("grant_type", "authorization_code");
        form.put("code", code);
        form.put("redirect_uri", properties.redirectUri());
        form.put("code_verifier", pending.verifier());

        JsonNode response = post(doc.tokenEndpoint(), form);
        if (response == null || !response.hasNonNull("id_token")) {
            throw ApiException.unauthorized("身份服务未返回 id_token，请重新登录");
        }
        String idToken = response.path("id_token").asText();
        JsonNode claims = verifyIdToken(idToken, pending.nonce());
        Identity identity = new Identity(
                claims.path("sub").asText(null),
                claims.path("preferred_username").asText(null),
                claims.path("name").asText(null),
                claims.path("picture").asText(null),
                claims.path("role").asText("user"));
        if (identity.sub() == null || identity.sub().isBlank()) {
            throw ApiException.unauthorized("id_token 缺少 sub，无法建立会话");
        }
        return new LoginResult(identity, pending.redirectAfter());
    }

    /** 单点登出：把浏览器送回身份服务的结束会话端点 */
    public String logoutUrl() {
        Map<String, String> params = new LinkedHashMap<>();
        params.put("post_logout_redirect_uri", properties.postLogoutRedirectUri());
        return discovery().endSessionEndpoint() + "?" + query(params);
    }

    // ------------------------------------------------------------------ 发现与密钥

    private Discovery discovery() {
        Discovery cached = discovery;
        if (cached != null && Instant.now().isBefore(discoveryAt.plus(CACHE_TTL))) {
            return cached;
        }
        JsonNode doc = get(properties.issuer() + "/.well-known/openid-configuration");
        if (doc == null) {
            throw ApiException.serviceUnavailable(50301, "无法读取身份服务的发现文档，请确认统一登录已启动");
        }
        Discovery loaded = new Discovery(
                doc.path("issuer").asText(properties.issuer()),
                doc.path("authorization_endpoint").asText(properties.issuer() + "/oidc/authorize"),
                doc.path("token_endpoint").asText(properties.issuer() + "/oidc/token"),
                doc.path("jwks_uri").asText(properties.issuer() + "/oidc/jwks"),
                doc.path("userinfo_endpoint").asText(properties.issuer() + "/oidc/userinfo"),
                doc.path("end_session_endpoint").asText(properties.issuer() + "/oidc/logout"));
        discovery = loaded;
        discoveryAt = Instant.now();
        return loaded;
    }

    private PublicKey signingKey(String kid) {
        Map<String, PublicKey> cached = jwks;
        if (kid != null && cached.containsKey(kid) && Instant.now().isBefore(jwksAt.plus(CACHE_TTL))) {
            return cached.get(kid);
        }
        refreshJwks();
        PublicKey key = jwks.get(kid);
        if (key == null && jwks.size() == 1) {
            // 身份服务只暴露一把钥匙时，kid 对不上也允许继续（轮换瞬间的容错）
            key = jwks.values().iterator().next();
        }
        if (key == null) {
            throw ApiException.unauthorized("无法验证 id_token 签名，请稍后重试");
        }
        return key;
    }

    private synchronized void refreshJwks() {
        JsonNode doc = get(discovery().jwksUri());
        if (doc == null) {
            throw ApiException.serviceUnavailable(50301, "无法读取身份服务公钥");
        }
        Map<String, PublicKey> loaded = new ConcurrentHashMap<>();
        for (JsonNode key : doc.path("keys")) {
            if (!"RSA".equals(key.path("kty").asText())) {
                continue;
            }
            try {
                BigInteger modulus = new BigInteger(1, Base64.getUrlDecoder().decode(key.path("n").asText()));
                BigInteger exponent = new BigInteger(1, Base64.getUrlDecoder().decode(key.path("e").asText()));
                PublicKey publicKey = KeyFactory.getInstance("RSA")
                        .generatePublic(new RSAPublicKeySpec(modulus, exponent));
                loaded.put(key.path("kid").asText(""), publicKey);
            } catch (Exception ignored) {
                // 单把钥匙解析失败不影响其他钥匙
            }
        }
        jwks = loaded;
        jwksAt = Instant.now();
    }

    private JsonNode verifyIdToken(String idToken, String expectedNonce) {
        String[] parts = idToken.split("\\.");
        if (parts.length != 3) {
            throw ApiException.unauthorized("id_token 格式不正确");
        }
        try {
            JsonNode header = mapper.readTree(Base64.getUrlDecoder().decode(pad(parts[0])));
            JsonNode claims = mapper.readTree(Base64.getUrlDecoder().decode(pad(parts[1])));
            PublicKey key = signingKey(header.path("kid").asText(null));

            Signature verifier = Signature.getInstance("SHA256withRSA");
            verifier.initVerify(key);
            verifier.update((parts[0] + "." + parts[1]).getBytes(StandardCharsets.US_ASCII));
            if (!verifier.verify(Base64.getUrlDecoder().decode(parts[2]))) {
                throw ApiException.unauthorized("id_token 签名校验失败");
            }

            if (!properties.issuer().equals(claims.path("iss").asText())) {
                throw ApiException.unauthorized("id_token 签发方不匹配");
            }
            boolean audience = false;
            JsonNode aud = claims.path("aud");
            if (aud.isTextual()) {
                audience = properties.clientId().equals(aud.asText());
            } else {
                for (JsonNode item : aud) {
                    if (properties.clientId().equals(item.asText())) {
                        audience = true;
                    }
                }
            }
            if (!audience) {
                throw ApiException.unauthorized("id_token 受众不匹配");
            }
            long exp = claims.path("exp").asLong(0);
            if (exp <= Instant.now().getEpochSecond()) {
                throw ApiException.unauthorized("id_token 已过期，请重新登录");
            }
            if (expectedNonce != null && !expectedNonce.equals(claims.path("nonce").asText())) {
                throw ApiException.unauthorized("id_token nonce 不匹配");
            }
            return claims;
        } catch (ApiException ex) {
            throw ex;
        } catch (Exception ex) {
            throw ApiException.unauthorized("id_token 校验失败，请重新登录");
        }
    }

    // ------------------------------------------------------------------ HTTP

    private JsonNode get(String url) {
        try {
            HttpRequest request = HttpRequest.newBuilder(URI.create(url))
                    .timeout(Duration.ofSeconds(5))
                    .GET()
                    .build();
            HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() / 100 != 2) {
                return null;
            }
            return mapper.readTree(response.body());
        } catch (Exception ex) {
            return null;
        }
    }

    private JsonNode post(String url, Map<String, String> form) {
        try {
            String body = query(form);
            String basic = Base64.getEncoder().encodeToString(
                    (properties.clientId() + ":" + properties.clientSecret()).getBytes(StandardCharsets.UTF_8));
            HttpRequest request = HttpRequest.newBuilder(URI.create(url))
                    .timeout(Duration.ofSeconds(8))
                    .header("Content-Type", "application/x-www-form-urlencoded")
                    .header("Authorization", "Basic " + basic)
                    .POST(HttpRequest.BodyPublishers.ofString(body))
                    .build();
            HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString());
            JsonNode json = mapper.readTree(response.body());
            if (response.statusCode() / 100 != 2) {
                String detail = json == null ? null : json.path("error_description").asText(null);
                throw ApiException.unauthorized(detail == null ? "登录凭据交换失败，请重新登录" : detail);
            }
            return json;
        } catch (ApiException ex) {
            throw ex;
        } catch (Exception ex) {
            throw ApiException.serviceUnavailable(50301, "无法连接身份服务，请稍后重试");
        }
    }

    // ------------------------------------------------------------------ 工具

    private String s256(String verifier) {
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256")
                    .digest(verifier.getBytes(StandardCharsets.UTF_8));
            return Base64.getUrlEncoder().withoutPadding().encodeToString(hash);
        } catch (Exception ex) {
            throw new IllegalStateException("缺少 SHA-256 实现", ex);
        }
    }

    private String randomToken() {
        byte[] bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    private String pad(String value) {
        return value + "=".repeat((4 - value.length() % 4) % 4);
    }

    private String query(Map<String, String> params) {
        StringBuilder builder = new StringBuilder();
        for (Map.Entry<String, String> entry : params.entrySet()) {
            if (entry.getValue() == null) {
                continue;
            }
            if (builder.length() > 0) {
                builder.append('&');
            }
            builder.append(URLEncoder.encode(entry.getKey(), StandardCharsets.UTF_8))
                    .append('=')
                    .append(URLEncoder.encode(entry.getValue(), StandardCharsets.UTF_8));
        }
        return builder.toString();
    }
}
