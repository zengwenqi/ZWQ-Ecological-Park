package com.agenthub.workflow.agent;

import com.agenthub.chat.stream.ClientGoneException;
import com.agenthub.common.error.BusinessException;
import com.agenthub.common.error.ErrorCode;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.Headers;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class HttpWorkflowAgentClientTest {

    private final ObjectMapper objectMapper = new ObjectMapper();
    private final AtomicReference<String> requestBody = new AtomicReference<>();
    private final AtomicReference<Headers> requestHeaders = new AtomicReference<>();
    private final AtomicReference<String> requestPath = new AtomicReference<>();

    private HttpServer server;
    private HttpWorkflowAgentClient client;
    private volatile int status;
    private volatile String responseBody;

    @BeforeEach
    void setUp() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/internal/v1/workflows", exchange -> {
            requestHeaders.set(exchange.getRequestHeaders());
            requestPath.set(exchange.getRequestURI().getPath());
            requestBody.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            byte[] payload = responseBody.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "text/event-stream; charset=utf-8");
            exchange.sendResponseHeaders(status, payload.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(payload);
            }
        });
        server.start();
        client = new HttpWorkflowAgentClient(
                "http://127.0.0.1:" + server.getAddress().getPort(),
                "local-dev-internal-token",
                Duration.ofSeconds(10),
                objectMapper,
                HttpClient.newHttpClient());
    }

    @AfterEach
    void tearDown() {
        server.stop(0);
    }

    @Test
    void forwards_run_events_and_reports_success() throws Exception {
        status = 200;
        responseBody = """
                event: start
                data: {"runId":"run-1","route":"workflow","mode":"workflow","startedAt":1700000000000}

                event: workflow_node
                data: {"runId":"run-1","nodeId":"n1","name":"入口","status":"running","attempt":1,"durationMs":0}

                event: token
                data: {"delta":"差旅"}

                event: workflow_node
                data: {"runId":"run-1","nodeId":"n1","name":"入口","status":"success","attempt":1,"durationMs":12}

                event: usage
                data: {"inputTokens":40,"outputTokens":12,"cost":0}

                event: done
                data: {"finishReason":"stop","durationMs":18,"messageId":null,"inputTokens":40,"outputTokens":12}

                """;
        List<String> forwarded = new ArrayList<>();

        HttpWorkflowAgentClient.StreamOutcome outcome = client.streamRun(
                "run-1", "wf-1", 3, "user-1",
                Map.of("topic", "差旅报销"), "trace-1",
                (event, data) -> forwarded.add(event));

        assertThat(outcome.success()).isTrue();
        assertThat(outcome.message()).isNull();
        assertThat(forwarded).containsExactly("start", "workflow_node", "token", "workflow_node", "usage", "done");
        assertThat(requestPath.get()).isEqualTo("/internal/v1/workflows/run");
        assertThat(requestHeaders.get().getFirst("X-Internal-Token")).isEqualTo("local-dev-internal-token");
        assertThat(requestHeaders.get().getFirst("X-Trace-Id")).isEqualTo("trace-1");
        assertThat(requestHeaders.get().getFirst("Accept")).isEqualTo("text/event-stream");

        JsonNode body = objectMapper.readTree(requestBody.get());
        assertThat(body.path("runId").asText()).isEqualTo("run-1");
        assertThat(body.path("workflowId").asText()).isEqualTo("wf-1");
        assertThat(body.path("workflowVersion").asInt()).isEqualTo(3);
        assertThat(body.path("userId").asText()).isEqualTo("user-1");
        assertThat(body.path("traceId").asText()).isEqualTo("trace-1");
        assertThat(body.path("inputs").path("topic").asText()).isEqualTo("差旅报销");
    }

    @Test
    void reports_failure_when_error_event_arrives() throws Exception {
        status = 200;
        responseBody = """
                event: workflow_node
                data: {"runId":"run-1","nodeId":"c1","name":"判断","status":"failed","attempt":1,"durationMs":5,"errorCode":"70001"}

                event: error
                data: {"code":70001,"message":"条件正则非法","retryable":true}

                event: done
                data: {"finishReason":"error","durationMs":8,"messageId":null,"inputTokens":0,"outputTokens":0}

                """;
        List<String> forwarded = new ArrayList<>();

        HttpWorkflowAgentClient.StreamOutcome outcome = client.streamRun(
                "run-1", "wf-1", 1, "user-1", Map.of(), null,
                (event, data) -> {
                    forwarded.add(event);
                    if ("workflow_node".equals(event)) {
                        assertThat(data.path("errorCode").asText()).isEqualTo("70001");
                    }
                });

        assertThat(outcome.success()).isFalse();
        assertThat(outcome.message()).isEqualTo("条件正则非法");
        assertThat(forwarded).containsExactly("workflow_node", "error", "done");
    }

    @Test
    void rerun_calls_rerun_path_with_from_node() throws Exception {
        status = 200;
        responseBody = "event: done\ndata: {\"finishReason\":\"stop\",\"durationMs\":5}\n\n";
        List<String> forwarded = new ArrayList<>();

        HttpWorkflowAgentClient.StreamOutcome outcome = client.streamRerun(
                "run-1", "c1", "user-1", "trace-1", (event, data) -> forwarded.add(event));

        assertThat(outcome.success()).isTrue();
        assertThat(forwarded).containsExactly("done");
        assertThat(requestPath.get()).isEqualTo("/internal/v1/workflows/runs/run-1/rerun");

        JsonNode body = objectMapper.readTree(requestBody.get());
        assertThat(body.path("fromNodeId").asText()).isEqualTo("c1");
        assertThat(body.path("userId").asText()).isEqualTo("user-1");
        assertThat(body.has("runId")).isFalse();
    }

    @Test
    void maps_http_failure_to_agent_unavailable() {
        status = 503;
        responseBody = "";

        assertThatThrownBy(() -> client.streamRun("run-1", "wf-1", 1, "user-1",
                Map.of(), null, (event, data) -> {
                }))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getErrorCode())
                .isEqualTo(ErrorCode.AGENT_UNAVAILABLE);
    }

    @Test
    void keeps_client_gone_exception_when_browser_disconnects() {
        status = 200;
        responseBody = "event: token\ndata: {\"delta\":\"差旅\"}\n\n";
        Map<String, Object> unused = new LinkedHashMap<>();

        assertThatThrownBy(() -> client.streamRun("run-1", "wf-1", 1, "user-1", unused, null,
                (event, data) -> {
                    throw new ClientGoneException();
                }))
                .isInstanceOf(ClientGoneException.class);
    }
}
