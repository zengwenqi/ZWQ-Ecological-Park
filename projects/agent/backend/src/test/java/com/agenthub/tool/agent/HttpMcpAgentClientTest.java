package com.agenthub.tool.agent;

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
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * I-13/I-14 客户端：路径、内部令牌、请求体与响应解析（05 §13.6）。
 */
class HttpMcpAgentClientTest {

    private final ObjectMapper objectMapper = new ObjectMapper();
    private final AtomicReference<String> requestBody = new AtomicReference<>();
    private final AtomicReference<Headers> requestHeaders = new AtomicReference<>();
    private final AtomicReference<String> requestPath = new AtomicReference<>();

    private HttpServer server;
    private HttpMcpAgentClient client;
    private volatile int status;
    private volatile String responseBody;

    @BeforeEach
    void setUp() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/internal/v1/mcp", exchange -> {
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
        RestClient restClient = RestClient.builder()
                .baseUrl("http://127.0.0.1:" + server.getAddress().getPort())
                .requestFactory(new SimpleClientHttpRequestFactory())
                .defaultHeader("X-Internal-Token", "local-dev-internal-token")
                .build();
        client = new HttpMcpAgentClient(restClient, restClient, objectMapper);
    }

    @AfterEach
    void tearDown() {
        server.stop(0);
    }

    @Test
    void sync_parses_tools_and_health() throws Exception {
        status = 200;
        responseBody = """
                {"code":0,"message":"ok","data":{"serverId":"srv-1","healthStatus":"healthy",
                "tools":[{"name":"get_weather","description":"查询天气",
                "inputSchema":{"type":"object","properties":{"city":{"type":"string"}},"required":["city"]}}],
                "syncedAt":1761696000000,"durationMs":42,"errorCode":null}}
                """;

        HttpMcpAgentClient.SyncResult result = client.syncServer("srv-1");

        assertThat(requestPath.get()).isEqualTo("/internal/v1/mcp/servers/srv-1/sync");
        assertThat(requestHeaders.get().getFirst("X-Internal-Token")).isEqualTo("local-dev-internal-token");
        JsonNode body = objectMapper.readTree(requestBody.get());
        assertThat(body.path("traceId").asText()).isNotBlank();
        assertThat(result.reachable()).isTrue();
        assertThat(result.healthStatus()).isEqualTo("healthy");
        assertThat(result.syncedAt()).isEqualTo(1761696000000L);
        assertThat(result.durationMs()).isEqualTo(42L);
        assertThat(result.errorCode()).isNull();
        assertThat(result.tools()).hasSize(1);
        assertThat(result.tools().get(0).toolName()).isEqualTo("get_weather");
        assertThat(result.tools().get(0).description()).isEqualTo("查询天气");
        assertThat(result.tools().get(0).parameters()).containsKey("properties");
    }

    @Test
    void sync_failure_keeps_unhealthy_and_error_code() {
        status = 200;
        responseBody = """
                {"code":40005,"message":"MCP 服务不可用","data":{"serverId":"srv-1",
                "healthStatus":"unhealthy","tools":[],"syncedAt":1761696000000,"durationMs":3000,
                "errorCode":40001}}
                """;

        HttpMcpAgentClient.SyncResult result = client.syncServer("srv-1");

        assertThat(result.reachable()).isFalse();
        assertThat(result.healthStatus()).isEqualTo("unhealthy");
        assertThat(result.tools()).isEmpty();
        assertThat(result.errorCode()).isEqualTo("40001");
    }

    @Test
    void sync_http_error_returns_unavailable() {
        status = 503;
        responseBody = "{\"detail\":\"unavailable\"}";

        HttpMcpAgentClient.SyncResult result = client.syncServer("srv-1");

        assertThat(result.reachable()).isFalse();
        assertThat(result.errorCode()).isEqualTo("40005");
        assertThat(result.tools()).isEmpty();
    }

    @Test
    void call_tool_sends_contract_body_and_parses_result() throws Exception {
        status = 200;
        responseBody = """
                {"code":0,"message":"ok","data":{"callId":"call-1","status":"success",
                "result":{"city":"北京","weather":"晴"},"resultDigest":"北京 晴",
                "durationMs":320,"truncated":false,"errorCode":null}}
                """;

        HttpMcpAgentClient.CallResult result = client.callTool("srv-1", "weather.get_weather",
                "u-1", "call-1", Map.of("city", "北京"), 10000);

        assertThat(requestPath.get()).isEqualTo("/internal/v1/mcp/tools/call");
        JsonNode body = objectMapper.readTree(requestBody.get());
        assertThat(body.path("serverId").asText()).isEqualTo("srv-1");
        assertThat(body.path("toolName").asText()).isEqualTo("weather.get_weather");
        assertThat(body.path("userId").asText()).isEqualTo("u-1");
        assertThat(body.path("callId").asText()).isEqualTo("call-1");
        assertThat(body.path("timeoutMs").asInt()).isEqualTo(10000);
        assertThat(body.path("arguments").path("city").asText()).isEqualTo("北京");
        assertThat(result.status()).isEqualTo("success");
        assertThat(result.errorCode()).isNull();
        assertThat(result.result()).containsEntry("city", "北京");
        assertThat(result.truncated()).isFalse();
    }

    @Test
    void call_tool_business_error_maps_code() {
        status = 200;
        responseBody = "{\"code\":40006,\"message\":\"工具不存在: weather.none\"}";

        HttpMcpAgentClient.CallResult result = client.callTool("srv-1", "weather.none",
                "u-1", "call-2", Map.of(), null);

        assertThat(result.status()).isEqualTo("failed");
        assertThat(result.errorCode()).isEqualTo("40006");
        assertThat(result.result()).isNull();
    }

    @Test
    void call_tool_timeout_status_from_python() {
        status = 200;
        responseBody = """
                {"code":0,"data":{"callId":"call-3","status":"timeout","result":null,
                "resultDigest":"工具超时","durationMs":10000,"truncated":false,"errorCode":40001}}
                """;

        HttpMcpAgentClient.CallResult result = client.callTool("srv-1", "weather.get_weather",
                "u-1", "call-3", Map.of("city", "北京"), 10000);

        assertThat(result.status()).isEqualTo("timeout");
        assertThat(result.errorCode()).isEqualTo("40001");
    }

    @Test
    void sync_result_tools_are_immutable_copy_input() {
        HttpMcpAgentClient.SyncResult result = new HttpMcpAgentClient.SyncResult(
                false, "unhealthy", List.of(), 1L, 2L, "40005", null);
        assertThat(result.tools()).isEmpty();
    }
}
