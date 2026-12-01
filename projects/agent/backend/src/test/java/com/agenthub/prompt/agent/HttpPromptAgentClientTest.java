package com.agenthub.prompt.agent;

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

class HttpPromptAgentClientTest {

    private final ObjectMapper objectMapper = new ObjectMapper();
    private final AtomicReference<String> requestBody = new AtomicReference<>();
    private final AtomicReference<Headers> requestHeaders = new AtomicReference<>();
    private final AtomicReference<String> requestPath = new AtomicReference<>();

    private HttpServer server;
    private HttpPromptAgentClient client;
    private volatile int status;
    private volatile String responseBody;

    @BeforeEach
    void setUp() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/internal/v1/prompts", exchange -> {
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
        client = new HttpPromptAgentClient(builder, objectMapper);
    }

    @AfterEach
    void tearDown() {
        server.stop(0);
    }

    @Test
    void invalidates_with_contract_body_and_auth_header() throws Exception {
        status = 200;
        responseBody = "{\"code\":0,\"message\":\"ok\",\"data\":{\"invalidated\":2}}";

        boolean ok = client.invalidate(List.of("chat.system", "rag.answer"));

        assertThat(ok).isTrue();
        assertThat(requestPath.get()).isEqualTo("/internal/v1/prompts/cache/invalidate");
        assertThat(requestHeaders.get().getFirst("X-Internal-Token")).isEqualTo("local-dev-internal-token");
        JsonNode body = objectMapper.readTree(requestBody.get());
        assertThat(body.path("keys").get(0).asText()).isEqualTo("chat.system");
        assertThat(body.path("keys").get(1).asText()).isEqualTo("rag.answer");
    }

    @Test
    void empty_keys_requests_full_cache_clear() throws Exception {
        status = 200;
        responseBody = "{\"code\":0,\"data\":{\"invalidated\":5}}";

        assertThat(client.invalidate(List.of())).isTrue();

        JsonNode body = objectMapper.readTree(requestBody.get());
        assertThat(body.has("keys")).isFalse();
    }

    @Test
    void business_error_is_logged_and_returns_false() {
        status = 200;
        responseBody = "{\"code\":90008,\"message\":\"内部令牌无效\"}";

        assertThat(client.invalidate(List.of("chat.system"))).isFalse();
    }

    @Test
    void http_error_returns_false_without_throwing() {
        status = 503;
        responseBody = "{\"detail\":\"unavailable\"}";

        assertThat(client.invalidate(List.of("chat.system"))).isFalse();
    }
}
