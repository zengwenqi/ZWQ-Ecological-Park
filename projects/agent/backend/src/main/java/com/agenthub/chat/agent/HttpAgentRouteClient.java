package com.agenthub.chat.agent;

import com.agenthub.config.AppProperties;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 调用 Python 智能面意图路由接口。Redis 二级缓存由智能面内部维护，Java 只透传 traceId。
 */
@Component
@ConditionalOnProperty(prefix = "agenthub.agent", name = "route-enabled", havingValue = "true")
public class HttpAgentRouteClient implements AgentRouteClient {

    private static final Logger log = LoggerFactory.getLogger(HttpAgentRouteClient.class);
    private static final String ROUTE_PATH = "/internal/v1/route";

    private final RestClient restClient;
    private final ObjectMapper objectMapper;

    @Autowired
    public HttpAgentRouteClient(AppProperties properties, ObjectMapper objectMapper) {
        this(buildBuilder(properties), objectMapper);
    }

    HttpAgentRouteClient(RestClient.Builder builder, ObjectMapper objectMapper) {
        this.restClient = builder.build();
        this.objectMapper = objectMapper;
    }

    private static RestClient.Builder buildBuilder(AppProperties properties) {
        AppProperties.Agent agent = properties.agent();
        int timeoutMillis = (int) agent.routeTimeout().toMillis();
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(Math.min(1000, timeoutMillis));
        factory.setReadTimeout(timeoutMillis);
        return RestClient.builder()
                .baseUrl(agent.baseUrl())
                .requestFactory(factory)
                .defaultHeader("X-Internal-Token", agent.internalToken());
    }

    @Override
    public AgentRouteDecision decide(AgentRouteQuery query) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("question", query.question());
        body.put("hasKbSelection", query.hasKbSelection());
        body.put("attachmentCount", query.attachmentCount());
        body.put("allowedToolCount", query.allowedToolCount());
        body.put("history", List.of());

        try {
            RestClient.RequestBodySpec spec = restClient.post()
                    .uri(ROUTE_PATH)
                    .contentType(MediaType.APPLICATION_JSON);
            if (StringUtils.hasText(query.traceId())) {
                spec = spec.header("X-Trace-Id", query.traceId());
            }
            String raw = spec.body(body).retrieve().body(String.class);
            AgentRouteDecision decision = parse(raw);
            log.info("智能面路由完成 route={} reason={} confidence={} cacheHit={} latencyMs={} allowedToolCount={}",
                    decision.route(), decision.reason(), decision.confidence(),
                    decision.cacheHit(), decision.latencyMs(), query.allowedToolCount());
            return decision;
        } catch (RestClientException | JsonProcessingException ex) {
            throw new AgentRouteException("调用智能面路由接口失败: " + ex.getMessage(), ex);
        }
    }

    private AgentRouteDecision parse(String raw) throws JsonProcessingException {
        if (!StringUtils.hasText(raw)) {
            throw new AgentRouteException("智能面路由接口返回为空");
        }
        JsonNode root = objectMapper.readTree(raw);
        int code = root.path("code").asInt(-1);
        if (code != 0) {
            throw new AgentRouteException(
                    "智能面路由接口错误码 " + code + ": " + root.path("message").asText(""));
        }
        JsonNode data = root.path("data");
        String route = data.path("route").asText("");
        if (!"fast".equals(route) && !"deep".equals(route)) {
            throw new AgentRouteException("智能面路由接口返回未知 route: " + route);
        }
        return new AgentRouteDecision(
                route,
                data.path("reason").asText("classifier"),
                data.path("confidence").asDouble(0.0),
                data.path("cacheHit").asBoolean(false),
                data.path("latencyMs").asInt(-1));
    }
}
