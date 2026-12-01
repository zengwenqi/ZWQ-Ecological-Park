package com.agenthub.prompt.agent;

import com.agenthub.config.AppProperties;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import org.springframework.web.client.RestClient;

import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 调用 Python 智能面 I-23 Prompt 缓存失效接口（05 §13.9）。
 *
 * <p>发布/回滚后的通知属于旁路能力：任何网络或业务错误只记录告警并返回
 * {@code false}，不阻断 Java 侧事务。固定使用 HTTP/1.1，规避 uvicorn 的 h2c 升级问题。</p>
 */
@Component
public class HttpPromptAgentClient {

    private static final Logger log = LoggerFactory.getLogger(HttpPromptAgentClient.class);
    private static final String INVALIDATE_PATH = "/internal/v1/prompts/cache/invalidate";
    private static final int CONNECT_TIMEOUT_MS = 1000;
    private static final Duration DEFAULT_READ_TIMEOUT = Duration.ofSeconds(3);

    private final RestClient restClient;
    private final ObjectMapper objectMapper;

    @Autowired
    public HttpPromptAgentClient(AppProperties properties, ObjectMapper objectMapper) {
        this(buildBuilder(properties), objectMapper);
    }

    HttpPromptAgentClient(RestClient.Builder builder, ObjectMapper objectMapper) {
        this.restClient = builder.build();
        this.objectMapper = objectMapper;
    }

    private static RestClient.Builder buildBuilder(AppProperties properties) {
        AppProperties.Agent agent = properties.agent();
        Duration readTimeout = agent.promptInvalidateTimeout() == null
                ? DEFAULT_READ_TIMEOUT
                : agent.promptInvalidateTimeout();
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(CONNECT_TIMEOUT_MS);
        factory.setReadTimeout((int) readTimeout.toMillis());
        return RestClient.builder()
                .baseUrl(agent.baseUrl())
                .requestFactory(factory)
                .defaultHeader("X-Internal-Token", agent.internalToken());
    }

    /**
     * 清除指定模板键的 Python 本地缓存；{@code keys} 为空表示清空全部。
     *
     * @return 是否成功受理；失败仅告警，最迟 5 分钟后由 TTL 自然过期
     */
    public boolean invalidate(List<String> keys) {
        Map<String, Object> body = new LinkedHashMap<>();
        if (keys != null && !keys.isEmpty()) {
            body.put("keys", keys);
        }
        try {
            String raw = restClient.post()
                    .uri(INVALIDATE_PATH)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(body)
                    .retrieve()
                    .body(String.class);
            if (!StringUtils.hasText(raw)) {
                log.warn("Prompt 缓存失效响应为空 keys={}", keys);
                return false;
            }
            JsonNode root = objectMapper.readTree(raw);
            int code = root.path("code").asInt(-1);
            if (code != 0) {
                log.warn("Prompt 缓存失效返回错误 keys={} code={} message={}",
                        keys, code, root.path("message").asText(""));
                return false;
            }
            log.info("Prompt 缓存失效完成 keys={} invalidated={}",
                    keys, root.path("data").path("invalidated").asInt(0));
            return true;
        } catch (Exception ex) {
            log.warn("Prompt 缓存失效调用失败 keys={}: {}", keys, ex.getMessage());
            return false;
        }
    }
}
