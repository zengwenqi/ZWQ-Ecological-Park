package com.agenthub.chat.agent;

import com.agenthub.common.error.BusinessException;
import com.agenthub.common.error.ErrorCode;
import com.agenthub.config.AppProperties;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 调用 Python 智能面 {@code POST /internal/v1/chat/stream} 的真实流式客户端。
 *
 * <p>{@code agenthub.agent.mock-enabled=false} 时启用；控制面已本地发送 {@code start/route/memory}，
 * 这里只转发上游的 token、引用、工具与用量事件，错误事件统一映射为业务异常。</p>
 */
@Component
@ConditionalOnProperty(prefix = "agenthub.agent", name = "mock-enabled", havingValue = "false")
public class HttpAgentStreamClient implements AgentStreamClient {

    private static final Logger log = LoggerFactory.getLogger(HttpAgentStreamClient.class);
    private static final String STREAM_PATH = "/internal/v1/chat/stream";
    private static final int DEFAULT_MAX_TOOL_CALLS = 200;
    private static final TypeReference<Map<String, Object>> ARGUMENTS_TYPE = new TypeReference<>() {
    };

    private final URI endpoint;
    private final String internalToken;
    private final String model;
    private final Duration streamTimeout;
    private final AppProperties.Agent.Context context;
    private final ObjectMapper objectMapper;
    private final HttpClient httpClient;

    @Autowired
    public HttpAgentStreamClient(AppProperties properties, ObjectMapper objectMapper) {
        this(
                URI.create(stripTrailingSlash(properties.agent().baseUrl()) + STREAM_PATH),
                properties.agent().internalToken(),
                properties.agent().model(),
                properties.agent().streamTimeout(),
                properties.agent().context(),
                objectMapper,
                HttpClient.newBuilder()
                        // uvicorn 不支持 h2c 升级，默认 HTTP/2 协商会导致请求体被丢弃（400 body required）
                        .version(HttpClient.Version.HTTP_1_1)
                        .connectTimeout(Duration.ofSeconds(5))
                        .build());
    }

    HttpAgentStreamClient(URI endpoint,
                          String internalToken,
                          String model,
                          Duration streamTimeout,
                          AppProperties.Agent.Context context,
                          ObjectMapper objectMapper,
                          HttpClient httpClient) {
        this.endpoint = endpoint;
        this.internalToken = internalToken;
        this.model = model;
        this.streamTimeout = streamTimeout;
        this.context = context;
        this.objectMapper = objectMapper;
        this.httpClient = httpClient;
    }

    /** 0 或空表示不限制时长：长任务只受 token 配额约束，不能被固定时长截断。 */
    private boolean timeoutEnabled() {
        return streamTimeout != null && !streamTimeout.isZero() && !streamTimeout.isNegative();
    }

    @Override
    public AgentUsage stream(AgentStreamRequest request, AgentEventSink sink) {
        UsageAccumulator usage = new UsageAccumulator();
        long startedAt = System.currentTimeMillis();
        try {
            HttpResponse<InputStream> response = httpClient.send(
                    buildRequest(request), HttpResponse.BodyHandlers.ofInputStream());
            if (response.statusCode() >= 400) {
                log.warn("智能面流式接口返回 status={} requestId={}", response.statusCode(), request.requestId());
                throw new BusinessException(ErrorCode.AGENT_UNAVAILABLE, "智能面服务暂时不可用");
            }
            try (InputStream body = response.body()) {
                readFrames(body, sink, usage, request.conversationId());
            }
            log.info("智能面流完成 requestId={} tokens={}/{} durationMs={}",
                    request.requestId(), usage.inputTokens, usage.outputTokens,
                    System.currentTimeMillis() - startedAt);
            return usage.toUsage();
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new BusinessException(ErrorCode.AGENT_EXECUTION_FAILED, "生成已被取消");
        } catch (IOException ex) {
            log.warn("智能面流式接口不可用 requestId={}: {}", request.requestId(), ex.getMessage());
            throw new BusinessException(ErrorCode.AGENT_UNAVAILABLE, "智能面服务不可用");
        }
    }

    private HttpRequest buildRequest(AgentStreamRequest request) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("requestId", request.requestId());
        if (StringUtils.hasText(request.traceId())) {
            body.put("traceId", request.traceId());
        }
        body.put("userId", request.userId());
        body.put("conversationId", request.conversationId());
        body.put("userMessageId", request.userMessageId());
        body.put("assistantMessageId", request.assistantMessageId());
        body.put("content", request.content());
        body.put("mode", effectiveMode(request));
        body.put("kbIds", request.kbIds() == null ? List.of() : request.kbIds());
        body.put("attachmentDocIds", request.attachmentDocIds() == null ? List.of() : request.attachmentDocIds());
        body.put("memoryEnabled", request.memorySnippets() != null && !request.memorySnippets().isEmpty());
        body.put("allowedTools", request.allowedTools() == null ? List.of() : request.allowedTools());
        body.put("model", StringUtils.hasText(request.model()) ? request.model() : model);
        // 自定义模型仅在显式传入时覆盖，缺省不写以保持原有行为
        if (StringUtils.hasText(request.baseUrl())) {
            body.put("baseUrl", request.baseUrl());
        }
        if (StringUtils.hasText(request.apiKey())) {
            body.put("apiKey", request.apiKey());
        }
        if (StringUtils.hasText(request.workspaceFolderId())) {
            body.put("workspaceFolderId", request.workspaceFolderId());
        }
        body.put("budget", Map.of(
                "contextTokens", context == null ? 8000 : context.budgetTokens(),
                "historyTurns", context == null ? 6 : context.recentRounds(),
                "maxToolCalls", DEFAULT_MAX_TOOL_CALLS));
        body.put("deadlineAt", timeoutEnabled() ? System.currentTimeMillis() + streamTimeout.toMillis() : 0L);
        body.put("memorySnippets", request.memorySnippets() == null ? List.of() : request.memorySnippets());
        if (StringUtils.hasText(request.summary())) {
            body.put("summary", request.summary());
        }
        body.put("history", toHistory(request.history()));

        HttpRequest.Builder builder = HttpRequest.newBuilder(endpoint)
                .header("X-Internal-Token", internalToken)
                .header("Content-Type", "application/json")
                .header("Accept", "text/event-stream");
        if (timeoutEnabled()) {
            builder.timeout(streamTimeout);
        }
        if (StringUtils.hasText(request.traceId())) {
            builder.header("X-Trace-Id", request.traceId());
        }
        try {
            return builder.POST(HttpRequest.BodyPublishers.ofString(
                    objectMapper.writeValueAsString(body), StandardCharsets.UTF_8)).build();
        } catch (JsonProcessingException ex) {
            throw new BusinessException(ErrorCode.AGENT_EXECUTION_FAILED, "智能面请求序列化失败");
        }
    }

    private String effectiveMode(AgentStreamRequest request) {
        String mode = request.mode();
        if (!StringUtils.hasText(mode) || "auto".equals(mode)) {
            mode = request.route();
        }
        return StringUtils.hasText(mode) ? mode : "fast";
    }

    private List<Map<String, String>> toHistory(List<AgentHistoryMessage> history) {
        if (history == null || history.isEmpty()) {
            return List.of();
        }
        return history.stream()
                .map(item -> Map.of("role", item.role(), "content", item.content()))
                .toList();
    }

    private void readFrames(InputStream body, AgentEventSink sink, UsageAccumulator usage,
                            String conversationId) throws IOException {
        BufferedReader reader = new BufferedReader(new InputStreamReader(body, StandardCharsets.UTF_8));
        String event = null;
        StringBuilder data = new StringBuilder();
        String line;
        while ((line = reader.readLine()) != null) {
            if (line.isEmpty()) {
                dispatch(event, data.toString(), sink, usage, conversationId);
                event = null;
                data.setLength(0);
                continue;
            }
            if (line.startsWith(":")) {
                continue;
            }
            if (line.startsWith("event:")) {
                event = line.substring("event:".length()).trim();
            } else if (line.startsWith("data:")) {
                if (!data.isEmpty()) {
                    data.append('\n');
                }
                data.append(line.substring("data:".length()).trim());
            }
        }
        dispatch(event, data.toString(), sink, usage, conversationId);
    }

    private void dispatch(String event, String raw, AgentEventSink sink, UsageAccumulator usage,
                          String conversationId) {
        if (event == null || raw.isEmpty()) {
            return;
        }
        JsonNode payload = parse(raw);
        switch (event) {
            case "token" -> {
                String delta = payload.path("delta").asText("");
                if (!delta.isEmpty()) {
                    sink.onToken(delta, payload.path("reasoning").asBoolean(false));
                }
            }
            case "citation" -> sink.onCitation(new AgentCitation(
                    payload.path("index").asInt(1),
                    payload.path("docId").asText(""),
                    payload.path("chunkId").asText(""),
                    payload.path("parentId").asText(""),
                    payload.path("title").asText(""),
                    payload.hasNonNull("page") ? payload.path("page").asInt() : null,
                    payload.path("score").asDouble(0.0),
                    payload.path("snippet").asText(""),
                    payload.path("headingPath").asText("")));
            case "tool_call" -> sink.onToolCall(new AgentToolCall(
                    payload.path("callId").asText(""),
                    payload.path("tool").asText(""),
                    payload.path("server").asText(""),
                    argumentsOf(payload.path("arguments")),
                    payload.path("startedAt").asLong(System.currentTimeMillis())));
            case "tool_result" -> sink.onToolResult(new AgentToolResult(
                    payload.path("callId").asText(""),
                    payload.path("tool").asText(""),
                    payload.path("status").asText("success"),
                    payload.path("durationMs").asInt(0),
                    payload.path("summary").asText(""),
                    payload.path("truncated").asBoolean(false),
                    payload.hasNonNull("errorCode") ? payload.path("errorCode").asText() : null));
            case "usage" -> {
                usage.inputTokens = payload.path("inputTokens").asInt(0);
                usage.outputTokens = payload.path("outputTokens").asInt(0);
                sink.onUsage(usage.inputTokens, usage.outputTokens);
            }
            case "memory" -> sink.onMemory(memoriesOf(payload.path("items")));
            case "workspace_change" -> sink.onWorkspaceChange(new AgentWorkspaceChange(
                    payload.path("changeId").asText(""),
                    payload.path("conversationId").asText(conversationId),
                    payload.path("op").asText(""),
                    payload.path("path").asText(""),
                    payload.path("status").asText("pending"),
                    payload.path("additions").asInt(0),
                    payload.path("deletions").asInt(0),
                    payload.path("revertible").asBoolean(true)));
            case "error" -> throw new BusinessException(ErrorCode.AGENT_EXECUTION_FAILED,
                    payload.path("message").asText("智能面执行失败"));
            case "start", "route", "done" -> {
                // 控制面已发送 start/route，done 由控制面统一收尾
            }
            default -> log.debug("忽略未知 SSE 事件 type={}", event);
        }
    }

    private JsonNode parse(String raw) {
        try {
            return objectMapper.readTree(raw);
        } catch (JsonProcessingException ex) {
            throw new BusinessException(ErrorCode.AGENT_EXECUTION_FAILED, "智能面事件解析失败");
        }
    }

    private Map<String, Object> argumentsOf(JsonNode node) {
        if (node == null || node.isMissingNode() || node.isNull()) {
            return Map.of();
        }
        return objectMapper.convertValue(node, ARGUMENTS_TYPE);
    }

    private List<AgentMemory> memoriesOf(JsonNode items) {
        if (items == null || !items.isArray() || items.isEmpty()) {
            return List.of();
        }
        List<AgentMemory> memories = new ArrayList<>();
        for (JsonNode item : items) {
            memories.add(new AgentMemory(
                    item.path("id").asText(""),
                    item.path("type").asText(""),
                    item.path("key").asText(""),
                    item.path("value").asText("")));
        }
        return memories;
    }

    private static String stripTrailingSlash(String value) {
        if (!StringUtils.hasText(value)) {
            return "";
        }
        return value.endsWith("/") ? value.substring(0, value.length() - 1) : value;
    }

    private static final class UsageAccumulator {
        private int inputTokens;
        private int outputTokens;

        private AgentUsage toUsage() {
            return inputTokens <= 0 && outputTokens <= 0 ? null : new AgentUsage(inputTokens, outputTokens);
        }
    }
}
