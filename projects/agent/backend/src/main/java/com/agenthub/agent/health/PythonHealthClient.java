package com.agenthub.agent.health;

import com.agenthub.common.error.BusinessException;
import com.agenthub.common.error.ErrorCode;
import com.agenthub.config.AppProperties;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

/**
 * 调用 Python 智能面健康检查 I-22（05 §13.10）。
 *
 * <p>固定 HTTP/1.1 与 2 秒超时；任何失败都以异常抛出，由
 * {@link PythonHealthMonitor} 统一折算为 down，不在这里吞掉。</p>
 */
@Component
public class PythonHealthClient {

    private static final String HEALTH_PATH = "/internal/v1/health";

    private final RestClient restClient;
    private final ObjectMapper objectMapper;

    @Autowired
    public PythonHealthClient(AppProperties properties, ObjectMapper objectMapper) {
        this(buildBuilder(properties), objectMapper);
    }

    PythonHealthClient(RestClient.Builder builder, ObjectMapper objectMapper) {
        this.restClient = builder.build();
        this.objectMapper = objectMapper;
    }

    private static RestClient.Builder buildBuilder(AppProperties properties) {
        AppProperties.Agent agent = properties.agent();
        AppProperties.Agent.Health health = agent.health() == null
                ? AppProperties.Agent.Health.DEFAULT : agent.health();
        Duration timeout = health.timeout() == null ? Duration.ofSeconds(2) : health.timeout();
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout((int) timeout.toMillis());
        factory.setReadTimeout((int) timeout.toMillis());
        return RestClient.builder()
                .baseUrl(agent.baseUrl())
                .requestFactory(factory)
                .defaultHeader("X-Internal-Token", agent.internalToken());
    }

    /**
     * 拉取一次健康快照；连接失败、非 2xx、信封非 0 或解析失败均抛 {@link BusinessException}。
     */
    public HealthReport report() {
        String raw;
        try {
            raw = restClient.get().uri(HEALTH_PATH).retrieve().body(String.class);
        } catch (RestClientException ex) {
            throw new BusinessException(ErrorCode.AGENT_UNAVAILABLE, "智能面健康检查不可用");
        }
        JsonNode root;
        try {
            root = objectMapper.readTree(raw == null ? "" : raw);
        } catch (JsonProcessingException ex) {
            throw new BusinessException(ErrorCode.AGENT_EXECUTION_FAILED, "智能面健康检查响应解析失败");
        }
        if (root.path("code").asInt(-1) != 0) {
            throw new BusinessException(ErrorCode.AGENT_EXECUTION_FAILED,
                    root.path("message").asText("智能面健康检查返回错误"));
        }
        JsonNode data = root.path("data");
        List<Component> components = new ArrayList<>();
        for (JsonNode node : data.path("components")) {
            components.add(new Component(
                    node.path("name").asText(""),
                    node.path("status").asText("down"),
                    node.path("latencyMs").asLong(0),
                    node.path("message").asText("")));
        }
        String status = data.path("status").asText("down");
        return new HealthReport(StringUtils.hasText(status) ? status : "down",
                data.path("version").asText(""), data.path("checkedAt").asLong(0), components);
    }

    /** I-22 响应 data。 */
    public record HealthReport(String status, String version, long checkedAt, List<Component> components) {
    }

    /** 单个依赖组件。 */
    public record Component(String name, String status, long latencyMs, String message) {
    }
}
