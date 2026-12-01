package com.agenthub.workflow.agent;

import com.agenthub.chat.stream.ClientGoneException;
import com.agenthub.common.error.BusinessException;
import com.agenthub.common.error.ErrorCode;
import com.agenthub.config.AppProperties;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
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
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/**
 * 调用 Python 智能面工作流内部接口（05 §13.8 I-19/I-21）的流式客户端。
 *
 * <p>{@code agenthub.agent.mock-enabled=false} 时由
 * {@link com.agenthub.workflow.service.WorkflowExecutionService} 使用：运行与节点记录由 Python 写入，
 * Java 只负责转发 SSE 事件、幂等重放与站内通知。</p>
 */
@Component
public class HttpWorkflowAgentClient {

    private static final Logger log = LoggerFactory.getLogger(HttpWorkflowAgentClient.class);
    private static final String RUN_PATH = "/internal/v1/workflows/run";
    private static final String RERUN_PATH = "/internal/v1/workflows/runs/%s/rerun";
    private static final Set<String> FORWARDED = Set.of("start", "workflow_node", "token", "usage", "error", "done");

    private final String baseUrl;
    private final String internalToken;
    private final Duration streamTimeout;
    private final ObjectMapper objectMapper;
    private final HttpClient httpClient;

    @Autowired
    public HttpWorkflowAgentClient(AppProperties properties, ObjectMapper objectMapper) {
        this(
                properties.agent().baseUrl(),
                properties.agent().internalToken(),
                properties.agent().streamTimeout(),
                objectMapper,
                HttpClient.newBuilder()
                        // uvicorn 不支持 h2c 升级，默认 HTTP/2 协商会导致请求体被丢弃（400 body required）
                        .version(HttpClient.Version.HTTP_1_1)
                        .connectTimeout(Duration.ofSeconds(5))
                        .build());
    }

    HttpWorkflowAgentClient(String baseUrl,
                            String internalToken,
                            Duration streamTimeout,
                            ObjectMapper objectMapper,
                            HttpClient httpClient) {
        this.baseUrl = stripTrailingSlash(baseUrl);
        this.internalToken = internalToken;
        this.streamTimeout = streamTimeout;
        this.objectMapper = objectMapper;
        this.httpClient = httpClient;
    }

    /** 0 或空表示不限制时长，工作流同样只受 token 配额约束。 */
    private boolean timeoutEnabled() {
        return streamTimeout != null && !streamTimeout.isZero() && !streamTimeout.isNegative();
    }

    /**
     * 触发一次新运行：Python 负责校验、创建运行并写入全部运行/节点记录。
     */
    public StreamOutcome streamRun(String runId,
                                   String workflowId,
                                   Integer workflowVersion,
                                   String userId,
                                   Map<String, Object> inputs,
                                   String traceId,
                                   WorkflowEventSink sink) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("runId", runId);
        body.put("workflowId", workflowId);
        body.put("workflowVersion", workflowVersion);
        body.put("userId", userId);
        body.put("inputs", inputs == null ? Map.of() : inputs);
        if (StringUtils.hasText(traceId)) {
            body.put("traceId", traceId);
        }
        return stream(RUN_PATH, body, traceId, sink);
    }

    /**
     * 从指定节点重跑：上游复用由 Python 快照完成，Java 不再回读节点摘要。
     */
    public StreamOutcome streamRerun(String runId,
                                     String fromNodeId,
                                     String userId,
                                     String traceId,
                                     WorkflowEventSink sink) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("fromNodeId", fromNodeId);
        body.put("userId", userId);
        if (StringUtils.hasText(traceId)) {
            body.put("traceId", traceId);
        }
        return stream(RERUN_PATH.formatted(runId), body, traceId, sink);
    }

    private StreamOutcome stream(String path, Map<String, Object> body, String traceId, WorkflowEventSink sink) {
        HttpResponse<InputStream> response;
        try {
            response = httpClient.send(
                    buildRequest(path, body, traceId), HttpResponse.BodyHandlers.ofInputStream());
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new BusinessException(ErrorCode.AGENT_EXECUTION_FAILED, "工作流执行已被取消");
        } catch (IOException ex) {
            log.warn("智能面工作流接口不可用 path={}: {}", path, ex.getMessage());
            throw new BusinessException(ErrorCode.AGENT_UNAVAILABLE, "智能面工作流服务不可用");
        }
        if (response.statusCode() >= 400) {
            log.warn("智能面工作流接口返回 status={} path={}", response.statusCode(), path);
            throw new BusinessException(ErrorCode.AGENT_UNAVAILABLE, "智能面工作流服务暂时不可用");
        }
        try (InputStream input = response.body()) {
            return readFrames(input, sink);
        } catch (ClientGoneException ex) {
            throw ex;
        } catch (IOException ex) {
            log.warn("智能面工作流事件流中断 path={}: {}", path, ex.getMessage());
            throw new BusinessException(ErrorCode.AGENT_UNAVAILABLE, "智能面工作流事件流中断");
        }
    }

    private HttpRequest buildRequest(String path, Map<String, Object> body, String traceId) {
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(baseUrl + path))
                .header("X-Internal-Token", internalToken)
                .header("Content-Type", "application/json")
                .header("Accept", "text/event-stream");
        if (timeoutEnabled()) {
            builder.timeout(streamTimeout);
        }
        if (StringUtils.hasText(traceId)) {
            builder.header("X-Trace-Id", traceId);
        }
        try {
            return builder.POST(HttpRequest.BodyPublishers.ofString(
                    objectMapper.writeValueAsString(body), StandardCharsets.UTF_8)).build();
        } catch (JsonProcessingException ex) {
            throw new BusinessException(ErrorCode.AGENT_EXECUTION_FAILED, "智能面工作流请求序列化失败");
        }
    }

    private StreamOutcome readFrames(InputStream body, WorkflowEventSink sink) throws IOException {
        BufferedReader reader = new BufferedReader(new InputStreamReader(body, StandardCharsets.UTF_8));
        String event = null;
        StringBuilder data = new StringBuilder();
        String finishReason = null;
        String message = null;
        String line;
        while ((line = reader.readLine()) != null) {
            if (line.isEmpty()) {
                FrameState state = dispatch(event, data.toString(), sink, finishReason, message);
                finishReason = state.finishReason();
                message = state.message();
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
        if (event != null && !data.isEmpty()) {
            FrameState state = dispatch(event, data.toString(), sink, finishReason, message);
            finishReason = state.finishReason();
            message = state.message();
        }
        boolean success = "stop".equals(finishReason) && message == null;
        if (!success && message == null) {
            message = "工作流执行未正常结束";
        }
        return new StreamOutcome(success, message);
    }

    private FrameState dispatch(String event, String raw, WorkflowEventSink sink,
                                String finishReason, String message) throws IOException {
        if (event == null || raw.isEmpty() || !FORWARDED.contains(event)) {
            return new FrameState(finishReason, message);
        }
        JsonNode payload = parse(raw);
        sink.onEvent(event, payload);
        return switch (event) {
            case "done" -> new FrameState(payload.path("finishReason").asText(""), message);
            case "error" -> new FrameState(finishReason, payload.path("message").asText("工作流执行失败"));
            default -> new FrameState(finishReason, message);
        };
    }

    private JsonNode parse(String raw) {
        try {
            return objectMapper.readTree(raw);
        } catch (JsonProcessingException ex) {
            throw new BusinessException(ErrorCode.AGENT_EXECUTION_FAILED, "智能面工作流事件解析失败");
        }
    }

    private static String stripTrailingSlash(String value) {
        if (!StringUtils.hasText(value)) {
            return "";
        }
        return value.endsWith("/") ? value.substring(0, value.length() - 1) : value;
    }

    private record FrameState(String finishReason, String message) {
    }

    /**
     * Python 事件转发回调；抛出 {@link ClientGoneException} 表示浏览器连接已断开。
     */
    @FunctionalInterface
    public interface WorkflowEventSink {
        void onEvent(String event, JsonNode data) throws IOException;
    }

    /**
     * @param success Python 以 {@code done(finishReason=stop)} 正常收尾
     * @param message 失败事件中的业务消息，成功时为 {@code null}
     */
    public record StreamOutcome(boolean success, String message) {
    }
}
