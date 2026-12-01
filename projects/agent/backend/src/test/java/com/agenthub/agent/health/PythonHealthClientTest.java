package com.agenthub.agent.health;

import com.agenthub.common.error.BusinessException;
import com.agenthub.common.error.ErrorCode;
import com.fasterxml.jackson.databind.ObjectMapper;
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
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class PythonHealthClientTest {

    private final AtomicReference<String> requestPath = new AtomicReference<>();
    private final AtomicReference<String> requestToken = new AtomicReference<>();

    private HttpServer server;
    private PythonHealthClient client;
    private volatile int status;
    private volatile String responseBody;

    @BeforeEach
    void setUp() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/internal/v1/health", exchange -> {
            requestPath.set(exchange.getRequestURI().getPath());
            requestToken.set(exchange.getRequestHeaders().getFirst("X-Internal-Token"));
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
        client = new PythonHealthClient(builder, new ObjectMapper());
    }

    @AfterEach
    void tearDown() {
        server.stop(0);
    }

    @Test
    void parses_envelope_and_components() {
        status = 200;
        responseBody = """
                {"code":0,"data":{"status":"degraded","version":"1.0.0","checkedAt":1761696000000,
                "components":[{"name":"mysql","status":"up","latencyMs":3},
                {"name":"embedding","status":"down","latencyMs":2000,"message":"connect timeout"}]}}
                """;

        PythonHealthClient.HealthReport report = client.report();

        assertThat(requestPath.get()).isEqualTo("/internal/v1/health");
        assertThat(requestToken.get()).isEqualTo("local-dev-internal-token");
        assertThat(report.status()).isEqualTo("degraded");
        assertThat(report.version()).isEqualTo("1.0.0");
        assertThat(report.checkedAt()).isEqualTo(1761696000000L);
        assertThat(report.components()).hasSize(2);
        assertThat(report.components().get(1).name()).isEqualTo("embedding");
        assertThat(report.components().get(1).status()).isEqualTo("down");
        assertThat(report.components().get(1).message()).isEqualTo("connect timeout");
    }

    @Test
    void http_error_maps_to_agent_unavailable() {
        status = 503;
        responseBody = "{\"detail\":\"unavailable\"}";

        assertThatThrownBy(() -> client.report())
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> assertThat(((BusinessException) ex).getErrorCode())
                        .isEqualTo(ErrorCode.AGENT_UNAVAILABLE));
    }

    @Test
    void non_zero_envelope_maps_to_execution_failed() {
        status = 200;
        responseBody = "{\"code\":50001,\"message\":\"内部错误\"}";

        assertThatThrownBy(() -> client.report())
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> assertThat(((BusinessException) ex).getErrorCode())
                        .isEqualTo(ErrorCode.AGENT_EXECUTION_FAILED));
    }
}
