package com.agenthub.sso.oidc;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.annotation.PostConstruct;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import java.math.BigInteger;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.MessageDigest;
import java.security.interfaces.RSAPrivateKey;
import java.security.interfaces.RSAPublicKey;
import java.security.spec.PKCS8EncodedKeySpec;
import java.util.Base64;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * id_token 签名密钥。
 *
 * <p>采用 RS256：RP 只拿公钥（JWKS）就能验签，不必共享对称密钥。
 * 私钥优先取配置 {@code agenthub.oidc.signing-key}（PKCS#8 Base64）；
 * 未配置时启动生成一对并写入 Redis 复用，避免每次重启换钥匙导致已发出的 id_token 全部失效。</p>
 */
@Service
public class OidcKeyService {

    private static final Logger log = LoggerFactory.getLogger(OidcKeyService.class);
    private static final String KEY_REDIS_KEY = "agenthub:oidc:signing-key";

    private final StringRedisTemplate redis;
    private final ObjectMapper mapper;
    private final OidcProperties properties;

    private volatile Material material;

    /** 签名物料：kid 由公钥指纹派生，轮换时自然变化 */
    public record Material(String kid, RSAPrivateKey privateKey, RSAPublicKey publicKey) {
    }

    private record Stored(String kid, String privateKey) {
    }

    public OidcKeyService(StringRedisTemplate redis, ObjectMapper mapper, OidcProperties properties) {
        this.redis = redis;
        this.mapper = mapper;
        this.properties = properties;
    }

    @PostConstruct
    void load() {
        if (!properties.enabled()) {
            return;
        }
        this.material = build();
        log.info("OIDC 签名密钥就绪 kid={}", material.kid());
    }

    public Material material() {
        Material current = material;
        if (current == null) {
            synchronized (this) {
                if (material == null) {
                    material = build();
                }
                current = material;
            }
        }
        return current;
    }

    public String kid() {
        return material().kid();
    }

    /** JWKS 文档：只暴露公钥的 n/e，符合 RFC 7517 */
    public Map<String, Object> jwks() {
        RSAPublicKey publicKey = material().publicKey();
        Map<String, Object> key = new LinkedHashMap<>();
        key.put("kty", "RSA");
        key.put("use", "sig");
        key.put("alg", "RS256");
        key.put("kid", material().kid());
        key.put("n", base64Url(unsigned(publicKey.getModulus())));
        key.put("e", base64Url(unsigned(publicKey.getPublicExponent())));
        return Map.of("keys", List.of(key));
    }

    private Material build() {
        if (properties.signingKey() != null && !properties.signingKey().isBlank()) {
            try {
                byte[] pkcs8 = Base64.getDecoder().decode(properties.signingKey().replaceAll("\\s+", ""));
                RSAPrivateKey privateKey = (RSAPrivateKey) KeyFactory.getInstance("RSA")
                        .generatePrivate(new PKCS8EncodedKeySpec(pkcs8));
                return materialOf(privateKey);
            } catch (Exception ex) {
                throw new IllegalStateException("agenthub.oidc.signing-key 解析失败，应为 PKCS#8 Base64", ex);
            }
        }
        Stored stored = readStored();
        if (stored != null) {
            try {
                byte[] pkcs8 = Base64.getDecoder().decode(stored.privateKey());
                RSAPrivateKey privateKey = (RSAPrivateKey) KeyFactory.getInstance("RSA")
                        .generatePrivate(new PKCS8EncodedKeySpec(pkcs8));
                Material restored = materialOf(privateKey);
                if (restored.kid().equals(stored.kid())) {
                    return restored;
                }
            } catch (Exception ex) {
                log.warn("Redis 中的 OIDC 签名密钥不可用，将重新生成：{}", ex.getMessage());
            }
        }
        Material generated = generate();
        try {
            redis.opsForValue().set(KEY_REDIS_KEY,
                    mapper.writeValueAsString(new Stored(generated.kid(), base64(generated.privateKey().getEncoded()))));
        } catch (Exception ex) {
            log.warn("OIDC 签名密钥写入 Redis 失败，重启后会轮换：{}", ex.getMessage());
        }
        return generated;
    }

    private Stored readStored() {
        try {
            String json = redis.opsForValue().get(KEY_REDIS_KEY);
            return json == null || json.isBlank() ? null : mapper.readValue(json, Stored.class);
        } catch (Exception ex) {
            log.warn("读取 Redis 中的 OIDC 签名密钥失败：{}", ex.getMessage());
            return null;
        }
    }

    private Material generate() {
        try {
            KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
            generator.initialize(2048);
            KeyPair pair = generator.generateKeyPair();
            return materialOf((RSAPrivateKey) pair.getPrivate(), (RSAPublicKey) pair.getPublic());
        } catch (Exception ex) {
            throw new IllegalStateException("无法生成 OIDC 签名密钥", ex);
        }
    }

    private Material materialOf(RSAPrivateKey privateKey) {
        try {
            KeyFactory factory = KeyFactory.getInstance("RSA");
            RSAPublicKey publicKey = (RSAPublicKey) factory.generatePublic(
                    new java.security.spec.RSAPublicKeySpec(privateKey.getModulus(), BigInteger.valueOf(65537)));
            return materialOf(privateKey, publicKey);
        } catch (Exception ex) {
            throw new IllegalStateException("无法从私钥推导公钥", ex);
        }
    }

    private Material materialOf(RSAPrivateKey privateKey, RSAPublicKey publicKey) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(publicKey.getEncoded());
            String kid = HexFormat.of().formatHex(hash, 0, 8);
            return new Material(kid, privateKey, publicKey);
        } catch (Exception ex) {
            throw new IllegalStateException("无法计算签名密钥指纹", ex);
        }
    }

    private static byte[] unsigned(BigInteger value) {
        byte[] bytes = value.toByteArray();
        if (bytes.length > 1 && bytes[0] == 0) {
            byte[] trimmed = new byte[bytes.length - 1];
            System.arraycopy(bytes, 1, trimmed, 0, trimmed.length);
            return trimmed;
        }
        return bytes;
    }

    private static String base64Url(byte[] bytes) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    private static String base64(byte[] bytes) {
        return Base64.getEncoder().encodeToString(bytes);
    }
}
