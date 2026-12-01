package com.agenthub.sso.common;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import javax.crypto.Cipher;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.PrivateKey;
import java.security.interfaces.RSAPrivateCrtKey;
import java.security.interfaces.RSAPublicKey;
import java.security.spec.PKCS8EncodedKeySpec;
import java.security.spec.RSAPublicKeySpec;
import java.util.Base64;

/**
 * 前端敏感字段传输加密：RSA-2048 PKCS#1 v1.5 分段解密。
 *
 * <p>协议与 Agent 控制台保持一致：密文形如 {@code AH1.<base64段1>.<base64段2>...}，
 * 明文按 UTF-8 每 245 字节一段（256 - 11 填充），每段独立 RSA 加密后 Base64，点号拼接，
 * 支持任意长度明文。公钥经 {@code GET /api/auth/public-key} 以 PEM 下发前端。</p>
 *
 * <p>私钥来自 {@code sso.security.rsa-private-key}（PKCS#8 Base64）；未配置时启动生成临时密钥对，
 * 重启后公钥变更，仅适合本地临时跑。</p>
 */
@Component
public class RsaCipher {

    private static final Logger log = LoggerFactory.getLogger(RsaCipher.class);

    /** 与前端 crypto.ts 的 PREFIX 必须一致 */
    public static final String PREFIX = "AH1.";
    private static final String TRANSFORMATION = "RSA/ECB/PKCS1Padding";

    private final PrivateKey privateKey;
    private final String publicKeyPem;

    public RsaCipher(@Value("${sso.security.rsa-private-key:}") String base64Pkcs8) {
        try {
            KeyFactory factory = KeyFactory.getInstance("RSA");
            if (StringUtils.hasText(base64Pkcs8)) {
                byte[] der = Base64.getDecoder().decode(base64Pkcs8.trim());
                this.privateKey = factory.generatePrivate(new PKCS8EncodedKeySpec(der));
                this.publicKeyPem = toPem(derivePublicKey(factory, privateKey).getEncoded());
                log.info("已加载固定 RSA 私钥（前端传输加密）");
            } else {
                KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
                generator.initialize(2048);
                KeyPair pair = generator.generateKeyPair();
                this.privateKey = pair.getPrivate();
                this.publicKeyPem = toPem(pair.getPublic().getEncoded());
                log.warn("未配置 sso.security.rsa-private-key，已生成临时 RSA 密钥对，重启后公钥会变");
            }
        } catch (Exception ex) {
            throw new IllegalStateException("RSA 密钥初始化失败", ex);
        }
    }

    /** X.509 PEM 公钥，供前端 jsencrypt 使用 */
    public String getPublicKeyPem() {
        return publicKeyPem;
    }

    public boolean isWrapped(String value) {
        return value != null && value.startsWith(PREFIX);
    }

    /**
     * 严格解密：密码类字段必须是密文，明文或解密失败一律拒绝，避免降级回明文传输。
     */
    public String decryptOrThrow(String cipher) {
        if (!isWrapped(cipher)) {
            throw ApiException.badRequest("密码需要加密后提交，请刷新页面重试");
        }
        String plain = decrypt(cipher);
        if (plain == null) {
            throw ApiException.badRequest("密码解密失败，请刷新页面重试");
        }
        return plain;
    }

    /** 分段解密，格式非法或解密失败返回 null */
    public String decrypt(String cipher) {
        if (!isWrapped(cipher)) {
            return null;
        }
        try {
            Cipher engine = Cipher.getInstance(TRANSFORMATION);
            engine.init(Cipher.DECRYPT_MODE, privateKey);
            String[] segments = cipher.substring(PREFIX.length()).split("\\.");
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            for (String segment : segments) {
                out.write(engine.doFinal(Base64.getDecoder().decode(segment)));
            }
            return out.toString(StandardCharsets.UTF_8);
        } catch (Exception ex) {
            log.warn("前端传输密文解密失败: {}", ex.getMessage());
            return null;
        }
    }

    private static RSAPublicKey derivePublicKey(KeyFactory factory, PrivateKey key) throws Exception {
        if (!(key instanceof RSAPrivateCrtKey crt)) {
            throw new IllegalStateException("RSA 私钥非 CRT 格式，无法派生公钥");
        }
        return (RSAPublicKey) factory.generatePublic(
                new RSAPublicKeySpec(crt.getModulus(), crt.getPublicExponent()));
    }

    private static String toPem(byte[] encoded) {
        String base64 = Base64.getMimeEncoder(64, "\n".getBytes(StandardCharsets.UTF_8)).encodeToString(encoded);
        return "-----BEGIN PUBLIC KEY-----\n" + base64 + "\n-----END PUBLIC KEY-----";
    }
}
