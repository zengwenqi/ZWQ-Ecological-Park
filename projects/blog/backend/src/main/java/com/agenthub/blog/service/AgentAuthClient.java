package com.agenthub.blog.service;

import com.agenthub.blog.common.error.ServiceUnavailableException;
import com.agenthub.blog.common.error.UnauthorizedException;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Service;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

/**
 * 调用 Agent 身份中心的认证接口。
 *
 * <p>blog 不接触明文密码，也不自行签发令牌：登录、注册、续期、资料查询全部转发给 Agent，
 * 由 Agent 完成 RSA 解密、风控与 Redis 会话管理。</p>
 */
@Service
public class AgentAuthClient {

    private final RestClient restClient;

    public AgentAuthClient(RestClient.Builder builder, @Value("${blog.agent.base-url}") String baseUrl) {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(Duration.ofSeconds(3));
        factory.setReadTimeout(Duration.ofSeconds(5));
        this.restClient = builder
                .baseUrl(baseUrl.replaceAll("/+$", ""))
                .requestFactory(factory)
                .build();
    }

    public record TokenPair(String accessToken, String refreshToken, long expiresIn) {
    }

    /** Agent 返回的用户资料，字段按需取用 */
    public record AgentUser(Long id,
                            String username,
                            String nickname,
                            String email,
                            String avatarUrl,
                            String role) {
    }

    /** 登录/验证码校验结果，challengeId 非空表示还需要邮箱验证码 */
    public record LoginData(String accessToken,
                            String refreshToken,
                            long expiresIn,
                            AgentUser user,
                            String challengeId,
                            String maskedEmail) {
    }

    /** Agent 统一响应结构，只关心 code / message / data */
    private record AgentResult<T>(int code, String message, T data) {
    }

    public TokenPair refresh(String refreshToken) {
        try {
            AgentResult<TokenPair> result = restClient.post()
                    .uri("/auth/refresh")
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(Map.of("refreshToken", refreshToken))
                    .retrieve()
                    .body(new ParameterizedTypeReference<AgentResult<TokenPair>>() {
                    });
            if (result == null || result.data() == null
                    || result.data().accessToken() == null || result.data().refreshToken() == null) {
                throw new ServiceUnavailableException("Agent 续期返回为空，请稍后重试");
            }
            if (result.code() != 0) {
                throw new UnauthorizedException(messageOrDefault(result.message(), "Refresh Token 无效或已使用"));
            }
            return result.data();
        } catch (HttpClientErrorException ex) {
            String detail = messageOrDefault(extractMessage(ex), "Refresh Token 无效或已使用");
            throw new UnauthorizedException(detail + "，请重新登录");
        } catch (RestClientException ex) {
            throw new ServiceUnavailableException("无法连接 Agent 服务，暂时无法自动续期");
        }
    }

    /** 取 RSA 公钥；Agent 可能返回纯字符串或 {publicKey: "..."} 两种形态 */
    public String publicKey() {
        try {
            AgentResult<Object> result = restClient.get()
                    .uri("/auth/public-key")
                    .retrieve()
                    .body(new ParameterizedTypeReference<AgentResult<Object>>() {
                    });
            Object data = result == null ? null : result.data();
            if (data instanceof String text && !text.isBlank()) {
                return text;
            }
            if (data instanceof Map<?, ?> map) {
                for (String key : List.of("publicKey", "key", "value")) {
                    Object value = map.get(key);
                    if (value instanceof String text && !text.isBlank()) {
                        return text;
                    }
                }
            }
            throw new ServiceUnavailableException("身份中心未返回可用的公钥");
        } catch (RestClientException ex) {
            throw new ServiceUnavailableException("无法连接身份中心，请稍后重试");
        }
    }

    /** 账号密码登录；不传 deviceId，避免触发新设备邮箱验证码 */
    public LoginData login(String account, String password, boolean rememberMe) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("account", account);
        body.put("password", password);
        body.put("rememberMe", rememberMe);
        body.put("deviceType", "web");
        return postLogin("/auth/login", body, "账号或密码不正确");
    }

    /** 新设备邮箱验证码校验 */
    public LoginData verify(String challengeId, String code) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("challengeId", challengeId);
        body.put("code", code);
        body.put("deviceType", "web");
        return postLogin("/auth/login/verify", body, "验证码不正确或已过期");
    }

    public AgentUser register(String username, String email, String password, String nickname) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("username", username);
        body.put("email", email);
        body.put("password", password);
        body.put("nickname", nickname);
        try {
            AgentResult<AgentUser> result = restClient.post()
                    .uri("/auth/register")
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(body)
                    .retrieve()
                    .body(new ParameterizedTypeReference<AgentResult<AgentUser>>() {
                    });
            if (result == null || result.code() != 0) {
                String message = result == null ? "注册失败，请稍后重试" : messageOrDefault(result.message(), "注册失败");
                throw new IllegalArgumentException(message);
            }
            return result.data();
        } catch (HttpClientErrorException ex) {
            throw new IllegalArgumentException(messageOrDefault(extractMessage(ex), "注册失败，请稍后重试"));
        } catch (RestClientException ex) {
            throw new ServiceUnavailableException("无法连接身份中心，请稍后重试");
        }
    }

    /** 用 access token 换取 Agent 侧完整资料，用于补全昵称与头像 */
    public AgentUser me(String accessToken) {
        try {
            AgentResult<AgentUser> result = restClient.get()
                    .uri("/auth/me")
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + accessToken)
                    .retrieve()
                    .body(new ParameterizedTypeReference<AgentResult<AgentUser>>() {
                    });
            if (result == null || result.code() != 0 || result.data() == null) {
                throw new UnauthorizedException(result == null ? "无法获取用户资料" : messageOrDefault(result.message(), "登录已失效"));
            }
            return result.data();
        } catch (HttpClientErrorException ex) {
            throw new UnauthorizedException(messageOrDefault(extractMessage(ex), "登录已失效，请重新登录"));
        } catch (RestClientException ex) {
            throw new ServiceUnavailableException("无法连接身份中心，请稍后重试");
        }
    }

    private LoginData postLogin(String uri, Map<String, Object> body, String fallback) {
        try {
            AgentResult<LoginData> result = restClient.post()
                    .uri(uri)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(body)
                    .retrieve()
                    .body(new ParameterizedTypeReference<AgentResult<LoginData>>() {
                    });
            if (result == null) {
                throw new ServiceUnavailableException("身份中心返回为空，请稍后重试");
            }
            if (result.code() != 0) {
                throw new UnauthorizedException(messageOrDefault(result.message(), fallback));
            }
            if (result.data() == null) {
                throw new ServiceUnavailableException("身份中心返回数据为空，请稍后重试");
            }
            return result.data();
        } catch (HttpClientErrorException ex) {
            throw new UnauthorizedException(messageOrDefault(extractMessage(ex), fallback));
        } catch (RestClientException ex) {
            throw new ServiceUnavailableException("无法连接身份中心，请稍后重试");
        }
    }

    private String extractMessage(HttpClientErrorException ex) {
        try {
            AgentResult<Object> body = ex.getResponseBodyAs(new ParameterizedTypeReference<AgentResult<Object>>() {
            });
            return body == null ? null : body.message();
        } catch (RuntimeException ignored) {
            return null;
        }
    }

    private String messageOrDefault(String message, String fallback) {
        return message == null || message.isBlank() ? fallback : message;
    }
}
