package com.agenthub.eval.agent;

import com.agenthub.common.error.BusinessException;
import com.agenthub.common.error.ErrorCode;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.Headers;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class HttpEvalAgentClientTest {

    private final ObjectMapper objectMapper = new ObjectMapper();
    private final AtomicReference<String> requestBody = new AtomicReference<>();
    private final AtomicReference<Headers> requestHeaders = new AtomicReference<>();
    private final AtomicReference<String> requestPath = new AtomicReference<>();

    private HttpServer server;
    private HttpEvalAgentClient client;
    private volatile int status;
    private volatile String responseBody;

    @BeforeEach
    void setUp() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/internal/v1/eval", exchange -> {
            requestHeaders.set(exchange.getRequestHeaders());
            requestPath.set(exchange.getRequestURI().getPath());
            requestBody.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            byte[] payload = responseBody.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json; charset=utf-8");
            exchange.sendResponseHeaders(status, payload.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(payload);
            }
        });
        server.start();
        RestClient.Builder builder = RestClient.builder()
                .baseUrl("http://127.0.0.1:" + server.getAddress().getPort())
                .requestFactory(new SimpleClientHttpRequestFactory())
                .defaultHeader("X-Internal-Token", "local-dev-internal-token");
        client = new HttpEvalAgentClient(builder, objectMapper);
    }

    @AfterEach
    void tearDown() {
        server.stop(0);
    }

    @Test
    void creates_run_with_contract_body_and_returns_created() throws Exception {
        status = 200;
        responseBody = """
                {"code":0,"data":{"runId":"run-1","datasetId":"ds-1","status":"pending","total":3,
                "createdAt":1700000000000}}
                """;

        HttpEvalAgentClient.RunCreated created = client.createRun(
                "run-1", "ds-1", "user-1", "数据集评测", config(), "trace-1");

        assertThat(created.runId()).isEqualTo("run-1");
        assertThat(created.datasetId()).isEqualTo("ds-1");
        assertThat(created.status()).isEqualTo("pending");
        assertThat(created.total()).isEqualTo(3);
        assertThat(requestPath.get()).isEqualTo("/internal/v1/eval/runs");
        assertThat(requestHeaders.get().getFirst("X-Internal-Token")).isEqualTo("local-dev-internal-token");
        assertThat(requestHeaders.get().getFirst("X-Trace-Id")).isEqualTo("trace-1");

        JsonNode body = objectMapper.readTree(requestBody.get());
        assertThat(body.path("runId").asText()).isEqualTo("run-1");
        assertThat(body.path("datasetId").asText()).isEqualTo("ds-1");
        assertThat(body.path("userId").asText()).isEqualTo("user-1");
        assertThat(body.path("name").asText()).isEqualTo("数据集评测");
        assertThat(body.path("traceId").asText()).isEqualTo("trace-1");
        assertThat(body.path("config").path("concurrency").asInt()).isEqualTo(5);
        assertThat(body.path("config").path("retrieval").path("rerankTopK").asInt()).isEqualTo(5);
    }

    @Test
    void maps_dataset_empty_business_code() {
        status = 200;
        responseBody = "{\"code\":60002,\"message\":\"评测数据集为空\",\"data\":null}";

        assertThatThrownBy(() -> client.createRun("run-1", "ds-1", "user-1", "n", config(), null))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> assertThat(((BusinessException) ex).getErrorCode())
                        .isEqualTo(ErrorCode.EVAL_DATASET_EMPTY));
    }

    @Test
    void maps_config_invalid_and_concurrency_business_codes() {
        status = 200;
        responseBody = "{\"code\":60007,\"message\":\"并发数必须大于 0\"}";

        assertThatThrownBy(() -> client.createRun("run-1", "ds-1", "user-1", "n", config(), null))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> assertThat(((BusinessException) ex).getErrorCode())
                        .isEqualTo(ErrorCode.EVAL_CONFIG_INVALID));

        responseBody = "{\"code\":60010,\"message\":\"并发数不能超过 10\"}";
        assertThatThrownBy(() -> client.createRun("run-1", "ds-1", "user-1", "n", config(), null))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> assertThat(((BusinessException) ex).getErrorCode())
                        .isEqualTo(ErrorCode.EVAL_CONCURRENCY_LIMIT));
    }

    @Test
    void http_error_maps_to_agent_unavailable() {
        status = 503;
        responseBody = "{\"detail\":\"unavailable\"}";

        assertThatThrownBy(() -> client.createRun("run-1", "ds-1", "user-1", "n", config(), null))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> assertThat(((BusinessException) ex).getErrorCode())
                        .isEqualTo(ErrorCode.AGENT_UNAVAILABLE));
    }

    @Test
    void cancels_and_retries_on_expected_paths() throws Exception {
        status = 200;
        responseBody = "{\"code\":0,\"data\":{\"status\":\"cancelled\"}}";
        client.cancel("run-1");
        assertThat(requestPath.get()).isEqualTo("/internal/v1/eval/runs/run-1/cancel");

        responseBody = "{\"code\":0,\"data\":{\"newRunId\":\"run-2\",\"total\":2,\"status\":\"pending\"}}";
        HttpEvalAgentClient.RetryResult result = client.retryFailed("run-1", "run-2", "trace-2", null);

        assertThat(requestPath.get()).isEqualTo("/internal/v1/eval/runs/run-1/retry-failed");
        assertThat(result.newRunId()).isEqualTo("run-2");
        assertThat(result.total()).isEqualTo(2);
        JsonNode body = objectMapper.readTree(requestBody.get());
        assertThat(body.path("newRunId").asText()).isEqualTo("run-2");
        assertThat(body.path("traceId").asText()).isEqualTo("trace-2");
    }

    private static Map<String, Object> config() {
        Map<String, Object> retrieval = new LinkedHashMap<>();
        retrieval.put("denseTopK", 20);
        retrieval.put("sparseTopK", 20);
        retrieval.put("rerankTopK", 5);
        retrieval.put("rrfK", 60);
        retrieval.put("rerankMinScore", 0.2D);
        retrieval.put("rerankEnabled", true);
        Map<String, Object> config = new LinkedHashMap<>();
        config.put("kbIds", java.util.List.of("kb-1"));
        config.put("retrieval", retrieval);
        config.put("promptVersions", Map.of());
        config.put("model", "deepseek-chat");
        config.put("judgeModel", "deepseek-chat");
        config.put("concurrency", 5);
        config.put("seed", 42);
        config.put("maxTokens", 1024);
        return config;
    }
}
