package com.agenthub.tool.agent;

import com.agenthub.common.api.Result;
import com.agenthub.common.error.ErrorCode;
import com.agenthub.common.util.Ulid;
import com.agenthub.config.AppProperties;
import com.agenthub.tool.entity.McpServer;
import com.agenthub.tool.entity.ToolCallLog;
import com.agenthub.tool.entity.ToolDefinition;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;

import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 调用 Python 智能面 MCP 内部接口 I-13/I-14（05 §13.6）。
 *
 * <p>固定 HTTP/1.1，规避 uvicorn 的 h2c 升级丢失请求体；同步与试用都是管理端动作，
 * 失败时返回不可用结果而不是抛异常，由调用方落库 {@code unhealthy} 或业务错误码。</p>
 */
@Component
public class HttpMcpAgentClient {

    private static final Logger log = LoggerFactory.getLogger(HttpMcpAgentClient.class);
    private static final String SYNC_PATH = "/internal/v1/mcp/servers/%s/sync";
    private static final String CALL_PATH = "/internal/v1/mcp/tools/call";
    private static final int CONNECT_TIMEOUT_MS = 1000;
    private static final Duration DEFAULT_SYNC_TIMEOUT = Duration.ofSeconds(15);
    private static final Duration DEFAULT_CALL_TIMEOUT = Duration.ofSeconds(15);

    private final RestClient syncClient;
    private final RestClient callClient;
    private final ObjectMapper objectMapper;

    @Autowired
    public HttpMcpAgentClient(AppProperties properties, ObjectMapper objectMapper) {
        this(builder(properties, syncTimeout(properties)), builder(properties, callTimeout(properties)),
                objectMapper);
    }

    HttpMcpAgentClient(RestClient syncClient, RestClient callClient, ObjectMapper objectMapper) {
        this.syncClient = syncClient;
        this.callClient = callClient;
        this.objectMapper = objectMapper;
    }

    /**
     * I-13：探测服务并同步工具清单，结果由 Java 回写 {@code mcp_server}。
     */
    public SyncResult syncServer(String serverId) {
        long startedAt = System.currentTimeMillis();
        try {
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("traceId", currentTraceId());
            String raw = syncClient.post()
                    .uri(String.format(SYNC_PATH, serverId))
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(body)
                    .retrieve()
                    .body(String.class);
            if (!StringUtils.hasText(raw)) {
                log.warn("MCP 同步响应为空 serverId={}", serverId);
                return unavailable(startedAt);
            }
            JsonNode root = objectMapper.readTree(raw);
            int code = root.path("code").asInt(-1);
            JsonNode data = root.path("data");
            if (data.isMissingNode() || data.isNull()) {
                log.warn("MCP 同步失败 serverId={} code={} message={}",
                        serverId, code, root.path("message").asText(""));
                return new SyncResult(false, McpServer.UNHEALTHY, List.of(),
                        elapsed(startedAt), System.currentTimeMillis(), String.valueOf(code),
                        root.path("message").asText("智能面同步失败"));
            }
            List<ToolDefinition> tools = new ArrayList<>();
            for (JsonNode node : data.path("tools")) {
                String name = node.path("name").asText("");
                if (!StringUtils.hasText(name)) {
                    continue;
                }
                tools.add(new ToolDefinition(name, node.path("description").asText(""),
                        toMap(node.path("inputSchema"))));
            }
            String health = data.path("healthStatus").asText(McpServer.UNKNOWN);
            String errorCode = textOrNull(data.path("errorCode"));
            String errorMessage = textOrNull(data.path("errorMessage"));
            if (errorCode == null && code != 0) {
                errorCode = String.valueOf(code);
            }
            if (errorMessage == null && code != 0) {
                errorMessage = root.path("message").asText("");
            }
            long durationMs = data.path("durationMs").asLong(elapsed(startedAt));
            long syncedAt = data.path("syncedAt").asLong(System.currentTimeMillis());
            boolean reachable = !StringUtils.hasText(errorCode) && McpServer.HEALTHY.equals(health);
            log.info("MCP 同步完成 serverId={} health={} tools={} durationMs={}",
                    serverId, health, tools.size(), durationMs);
            return new SyncResult(reachable, health, tools, durationMs, syncedAt, errorCode, errorMessage);
        } catch (Exception ex) {
            log.warn("MCP 同步调用失败 serverId={}: {}", serverId, ex.getMessage());
            return unavailable(startedAt);
        }
    }

    /**
     * I-14：执行单次工具调用，状态与错误码沿用 Python 返回。
     */
    public CallResult callTool(String serverId,
                               String toolName,
                               String userId,
                               String callId,
                               Map<String, Object> arguments,
                               Integer timeoutMs) {
        long startedAt = System.currentTimeMillis();
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("traceId", currentTraceId());
        body.put("userId", userId);
        body.put("serverId", serverId);
        body.put("toolName", toolName);
        body.put("callId", callId);
        body.put("arguments", arguments == null ? Map.of() : arguments);
        if (timeoutMs != null) {
            body.put("timeoutMs", timeoutMs);
        }
        try {
            String raw = callClient.post()
                    .uri(CALL_PATH)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(body)
                    .retrieve()
                    .body(String.class);
            if (!StringUtils.hasText(raw)) {
                return failed(startedAt, ErrorCode.MCP_UNAVAILABLE, "工具调用响应为空");
            }
            JsonNode root = objectMapper.readTree(raw);
            int code = root.path("code").asInt(-1);
            if (code != 0) {
                return new CallResult(ToolCallLog.STATUS_FAILED, null, "",
                        elapsed(startedAt), false, String.valueOf(code),
                        root.path("message").asText("工具调用失败"));
            }
            JsonNode data = root.path("data");
            JsonNode resultNode = data.path("result");
            Map<String, Object> result = null;
            if (resultNode.isObject()) {
                result = toMap(resultNode);
            } else if (!resultNode.isMissingNode() && !resultNode.isNull()) {
                result = Map.of("value", objectMapper.convertValue(resultNode, Object.class));
            }
            return new CallResult(
                    data.path("status").asText(ToolCallLog.STATUS_FAILED),
                    result,
                    data.path("resultDigest").asText(""),
                    data.path("durationMs").asLong(elapsed(startedAt)),
                    data.path("truncated").asBoolean(false),
                    textOrNull(data.path("errorCode")),
                    data.path("resultDigest").asText(""));
        } catch (ResourceAccessException ex) {
            boolean timeout = ex.getCause() instanceof java.net.SocketTimeoutException;
            log.warn("MCP 工具调用网络异常 serverId={} tool={} timeout={}: {}",
                    serverId, toolName, timeout, ex.getMessage());
            return failed(startedAt, timeout ? ErrorCode.TOOL_TIMEOUT : ErrorCode.MCP_UNAVAILABLE,
                    timeout ? "工具调用超时" : "MCP 服务不可用");
        } catch (Exception ex) {
            log.warn("MCP 工具调用失败 serverId={} tool={}: {}", serverId, toolName, ex.getMessage());
            return failed(startedAt, ErrorCode.MCP_UNAVAILABLE, "MCP 服务不可用");
        }
    }

    private SyncResult unavailable(long startedAt) {
        return new SyncResult(false, McpServer.UNHEALTHY, List.of(),
                elapsed(startedAt), System.currentTimeMillis(),
                String.valueOf(ErrorCode.MCP_UNAVAILABLE.getCode()),
                "智能面不可达或返回异常，请确认 Python 服务运行在配置地址");
    }

    private CallResult failed(long startedAt, ErrorCode errorCode, String message) {
        String status = errorCode == ErrorCode.TOOL_TIMEOUT
                ? ToolCallLog.STATUS_TIMEOUT : ToolCallLog.STATUS_FAILED;
        return new CallResult(status, null, "", elapsed(startedAt), false,
                String.valueOf(errorCode.getCode()), message);
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> toMap(JsonNode node) {
        if (node == null || node.isMissingNode() || node.isNull() || !node.isObject()) {
            return Map.of();
        }
        return objectMapper.convertValue(node, new TypeReference<Map<String, Object>>() {
        });
    }

    private static String textOrNull(JsonNode node) {
        return node == null || node.isMissingNode() || node.isNull() ? null : node.asText(null);
    }

    private static long elapsed(long startedAt) {
        return System.currentTimeMillis() - startedAt;
    }

    private static String currentTraceId() {
        String traceId = MDC.get(Result.TRACE_ID_MDC_KEY);
        return StringUtils.hasText(traceId) ? traceId : Ulid.generate();
    }

    private static Duration syncTimeout(AppProperties properties) {
        AppProperties.Agent.Mcp mcp = properties.agent().mcp();
        return mcp == null || mcp.syncTimeout() == null ? DEFAULT_SYNC_TIMEOUT : mcp.syncTimeout();
    }

    private static Duration callTimeout(AppProperties properties) {
        AppProperties.Agent.Mcp mcp = properties.agent().mcp();
        return mcp == null || mcp.callTimeout() == null ? DEFAULT_CALL_TIMEOUT : mcp.callTimeout();
    }

    private static RestClient builder(AppProperties properties, Duration readTimeout) {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(CONNECT_TIMEOUT_MS);
        // 试用请求多留 1 秒，便于拿到 Python 返回的超时错误码而不是本地断连
        factory.setReadTimeout((int) readTimeout.plusSeconds(1).toMillis());
        return RestClient.builder()
                .baseUrl(properties.agent().baseUrl())
                .requestFactory(factory)
                .defaultHeader("X-Internal-Token", properties.agent().internalToken())
                .build();
    }

    /**
     * @param reachable 是否完成握手并拿到工具清单
     * @param healthStatus Python 返回的健康状态，取值 healthy/unhealthy
     * @param tools 最新工具清单，失败时为空
     * @param errorCode 失败错误码字符串，成功为 null
     * @param errorMessage 具体失败原因，成功为 null
     */
    public record SyncResult(boolean reachable,
                             String healthStatus,
                             List<ToolDefinition> tools,
                             long durationMs,
                             long syncedAt,
                             String errorCode,
                             String errorMessage) {
    }

    /**
     * @param status success/failed/timeout
     * @param result 工具返回内容，失败为 null
     * @param resultDigest Python 侧的结果摘要
     * @param errorCode 失败错误码字符串，成功为 null
     * @param message 失败提示，成功为摘要文本
     */
    public record CallResult(String status,
                             Map<String, Object> result,
                             String resultDigest,
                             long durationMs,
                             boolean truncated,
                             String errorCode,
                             String message) {
    }
}
