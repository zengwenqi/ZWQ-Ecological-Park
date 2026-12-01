package com.agenthub.memory.agent;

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
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * I-08 摘要、I-09 抽取、I-10/I-11 删除与清空客户端：路径、内部令牌、请求体与响应解析（05 §13.5）。
 */
class HttpMemoryAgentClientTest {

    private final ObjectMapper objectMapper = new ObjectMapper();
    private final AtomicReference<String> requestBody = new AtomicReference<>();
    private final AtomicReference<Headers> requestHeaders = new AtomicReference<>();
    private final AtomicReference<String> requestPath = new AtomicReference<>();
    private final AtomicReference<String> requestMethod = new AtomicReference<>();
    private final AtomicReference<String> requestQuery = new AtomicReference<>();

    private HttpServer server;
    private HttpMemoryAgentClient client;
    private volatile int status;
    private volatile String responseBody;

    @BeforeEach
    void setUp() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/internal/v1/memory", exchange -> {
            requestHeaders.set(exchange.getRequestHeaders());
            requestPath.set(exchange.getRequestURI().getPath());
            requestMethod.set(exchange.getRequestMethod());
            requestQuery.set(exchange.getRequestURI().getQuery());
            requestBody.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            if (status == 204) {
                exchange.sendResponseHeaders(204, -1);
                exchange.close();
                return;
            }
            byte[] payload = responseBody.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json; charset=utf-8");
            exchange.sendResponseHeaders(status, payload.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(payload);
            }
        });
        server.start();
        RestClient restClient = RestClient.builder()
                .baseUrl("http://127.0.0.1:" + server.getAddress().getPort())
                .requestFactory(new SimpleClientHttpRequestFactory())
                .defaultHeader("X-Internal-Token", "local-dev-internal-token")
                .build();
        client = new HttpMemoryAgentClient(restClient, objectMapper);
    }

    @AfterEach
    void tearDown() {
        server.stop(0);
    }

    @Test
    void summarize_sends_contract_body_and_parses_result() throws Exception {
        status = 200;
        responseBody = """
                {"code":0,"message":"ok","data":{"summary":"用户在讨论差旅报销标准",
                "tokensIn":2860,"tokensOut":312,"coversUpToMessageId":"m-9",
                "model":"deepseek-chat","cost":0.0021,"truncated":false}}
                """;

        HttpMemoryAgentClient.SummaryResult result = client.summarize(
                "u-1", "c-1", "m-1", "m-9", "此前摘要", 500);

        assertThat(requestPath.get()).isEqualTo("/internal/v1/memory/summary");
        assertThat(requestHeaders.get().getFirst("X-Internal-Token")).isEqualTo("local-dev-internal-token");
        JsonNode body = objectMapper.readTree(requestBody.get());
        assertThat(body.path("traceId").asText()).isNotBlank();
        assertThat(body.path("userId").asText()).isEqualTo("u-1");
        assertThat(body.path("conversationId").asText()).isEqualTo("c-1");
        assertThat(body.path("fromMessageId").asText()).isEqualTo("m-1");
        assertThat(body.path("toMessageId").asText()).isEqualTo("m-9");
        assertThat(body.path("previousSummary").asText()).isEqualTo("此前摘要");
        assertThat(body.path("maxTokens").asInt()).isEqualTo(500);
        assertThat(result.success()).isTrue();
        assertThat(result.summary()).isEqualTo("用户在讨论差旅报销标准");
        assertThat(result.tokensIn()).isEqualTo(2860);
        assertThat(result.tokensOut()).isEqualTo(312);
        assertThat(result.coversUpToMessageId()).isEqualTo("m-9");
        assertThat(result.model()).isEqualTo("deepseek-chat");
        assertThat(result.truncated()).isFalse();
        assertThat(result.errorCode()).isNull();
    }

    @Test
    void summarize_omits_blank_previous_summary_and_clamps_max_tokens() throws Exception {
        status = 200;
        responseBody = """
                {"code":0,"data":{"summary":"摘要","coversUpToMessageId":"m-2","model":"deepseek-chat"}}
                """;

        client.summarize("u-1", "c-1", "m-1", "m-2", "  ", 5000);

        JsonNode body = objectMapper.readTree(requestBody.get());
        assertThat(body.has("previousSummary")).isFalse();
        assertThat(body.path("maxTokens").asInt()).isEqualTo(2000);
    }

    @Test
    void summarize_business_error_returns_code() {
        status = 200;
        responseBody = "{\"code\":20014,\"message\":\"会话消息读取失败\"}";

        HttpMemoryAgentClient.SummaryResult result = client.summarize(
                "u-1", "c-1", "m-1", "m-2", null, 500);

        assertThat(result.success()).isFalse();
        assertThat(result.summary()).isNull();
        assertThat(result.errorCode()).isEqualTo("20014");
    }

    @Test
    void summarize_http_error_returns_20014() {
        status = 503;
        responseBody = "{\"detail\":\"unavailable\"}";

        HttpMemoryAgentClient.SummaryResult result = client.summarize(
                "u-1", "c-1", "m-1", "m-2", null, 500);

        assertThat(result.success()).isFalse();
        assertThat(result.errorCode()).isEqualTo("20014");
    }

    @Test
    void extract_sends_contract_body_and_parses_result() throws Exception {
        status = 200;
        responseBody = """
                {"code":0,"data":{"created":1,"merged":1,"skipped":2,"items":[
                {"id":"mem-1","type":"preference","key":"回答风格",
                "value":"偏好先给结论再给依据","confidence":0.92}]}}
                """;

        HttpMemoryAgentClient.ExtractResult result = client.extract(
                "u-1", "c-1", List.of("m-1", "m-2"), 0.6);

        assertThat(requestPath.get()).isEqualTo("/internal/v1/memory/extract");
        assertThat(requestHeaders.get().getFirst("X-Internal-Token")).isEqualTo("local-dev-internal-token");
        JsonNode body = objectMapper.readTree(requestBody.get());
        assertThat(body.path("traceId").asText()).isNotBlank();
        assertThat(body.path("userId").asText()).isEqualTo("u-1");
        assertThat(body.path("conversationId").asText()).isEqualTo("c-1");
        assertThat(body.path("messageIds").size()).isEqualTo(2);
        assertThat(body.path("messageIds").get(0).asText()).isEqualTo("m-1");
        assertThat(body.path("minConfidence").asDouble()).isEqualTo(0.6D);
        assertThat(result.success()).isTrue();
        assertThat(result.created()).isEqualTo(1);
        assertThat(result.merged()).isEqualTo(1);
        assertThat(result.skipped()).isEqualTo(2);
        assertThat(result.items()).hasSize(1);
        assertThat(result.items().get(0).key()).isEqualTo("回答风格");
        assertThat(result.items().get(0).confidence()).isEqualTo(0.92D);
        assertThat(result.errorCode()).isNull();
    }

    @Test
    void extract_business_error_returns_50006() {
        status = 200;
        responseBody = "{\"code\":50006,\"message\":\"记忆抽取失败\"}";

        HttpMemoryAgentClient.ExtractResult result = client.extract(
                "u-1", "c-1", List.of("m-1"), 0.6);

        assertThat(result.success()).isFalse();
        assertThat(result.items()).isEmpty();
        assertThat(result.errorCode()).isEqualTo("50006");
    }

    @Test
    void extract_http_error_returns_50006() {
        status = 500;
        responseBody = "{\"detail\":\"internal error\"}";

        HttpMemoryAgentClient.ExtractResult result = client.extract(
                "u-1", "c-1", List.of("m-1"), 0.6);

        assertThat(result.success()).isFalse();
        assertThat(result.errorCode()).isEqualTo("50006");
    }

    @Test
    void extract_empty_message_ids_skips_remote_call() {
        HttpMemoryAgentClient.ExtractResult result = client.extract(
                "u-1", "c-1", List.of(), 0.6);

        assertThat(result.success()).isFalse();
        assertThat(result.errorCode()).isEqualTo("50006");
        assertThat(requestPath.get()).isNull();
    }

    @Test
    void deleteItem_sends_user_id_and_treats_204_as_success() {
        status = 204;
        responseBody = "";

        HttpMemoryAgentClient.ManageResult result = client.deleteItem("u-1", "mem-1");

        assertThat(requestMethod.get()).isEqualTo("DELETE");
        assertThat(requestPath.get()).isEqualTo("/internal/v1/memory/items/mem-1");
        assertThat(requestQuery.get()).isEqualTo("userId=u-1");
        assertThat(requestHeaders.get().getFirst("X-Internal-Token")).isEqualTo("local-dev-internal-token");
        assertThat(result.success()).isTrue();
        assertThat(result.deleted()).isEqualTo(1);
        assertThat(result.errorCode()).isNull();
    }

    @Test
    void deleteItem_not_found_returns_50003() {
        status = 200;
        responseBody = "{\"code\":50003,\"message\":\"记忆不存在或不属于当前用户\"}";

        HttpMemoryAgentClient.ManageResult result = client.deleteItem("u-2", "mem-1");

        assertThat(result.success()).isFalse();
        assertThat(result.errorCode()).isEqualTo("50003");
    }

    @Test
    void deleteItem_network_error_returns_50006() {
        server.stop(0);

        HttpMemoryAgentClient.ManageResult result = client.deleteItem("u-1", "mem-1");

        assertThat(result.success()).isFalse();
        assertThat(result.deleted()).isZero();
        assertThat(result.errorCode()).isEqualTo("50006");
    }

    @Test
    void clearItems_returns_deleted_count() {
        status = 200;
        responseBody = "{\"code\":0,\"message\":\"ok\",\"data\":{\"deleted\":2}}";

        HttpMemoryAgentClient.ManageResult result = client.clearItems("u-1");

        assertThat(requestMethod.get()).isEqualTo("DELETE");
        assertThat(requestPath.get()).isEqualTo("/internal/v1/memory/items");
        assertThat(requestQuery.get()).isEqualTo("userId=u-1");
        assertThat(requestHeaders.get().getFirst("X-Internal-Token")).isEqualTo("local-dev-internal-token");
        assertThat(result.success()).isTrue();
        assertThat(result.deleted()).isEqualTo(2);
        assertThat(result.errorCode()).isNull();
    }

    @Test
    void clearItems_business_error_returns_code() {
        status = 200;
        responseBody = "{\"code\":50006,\"message\":\"记忆清空失败\"}";

        HttpMemoryAgentClient.ManageResult result = client.clearItems("u-1");

        assertThat(result.success()).isFalse();
        assertThat(result.deleted()).isZero();
        assertThat(result.errorCode()).isEqualTo("50006");
    }
}
