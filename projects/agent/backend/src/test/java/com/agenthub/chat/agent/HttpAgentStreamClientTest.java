package com.agenthub.chat.agent;

import com.agenthub.common.error.BusinessException;
import com.agenthub.common.error.ErrorCode;
import com.agenthub.config.AppProperties;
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
import java.net.URI;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class HttpAgentStreamClientTest {

    private final ObjectMapper objectMapper = new ObjectMapper();
    private final AtomicReference<String> requestBody = new AtomicReference<>();
    private final AtomicReference<Headers> requestHeaders = new AtomicReference<>();

    private HttpServer server;
    private HttpAgentStreamClient client;
    private volatile int status;
    private volatile String responseBody;

    @BeforeEach
    void setUp() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/internal/v1/chat/stream", exchange -> {
            requestHeaders.set(exchange.getRequestHeaders());
            requestBody.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            byte[] payload = responseBody.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "text/event-stream; charset=utf-8");
            exchange.sendResponseHeaders(status, payload.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(payload);
            }
        });
        server.start();
        client = new HttpAgentStreamClient(
                URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/internal/v1/chat/stream"),
                "local-dev-internal-token",
                "deepseek-chat",
                Duration.ofSeconds(10),
                AppProperties.Agent.Context.DEFAULT,
                objectMapper,
                HttpClient.newHttpClient());
    }

    @AfterEach
    void tearDown() {
        server.stop(0);
    }

    @Test
    void forwards_tokens_citations_tools_memory_and_usage() throws Exception {
        status = 200;
        responseBody = """
                event: start
                data: {"messageId":"msg-a-1","model":"deepseek-chat"}

                event: route
                data: {"route":"deep","reason":"classifier"}

                event: citation
                data: {"index":1,"docId":"doc-1","chunkId":"chunk-9","parentId":"parent-3","title":"差旅报销制度","page":3,"score":0.912,"snippet":"住宿标准为每晚 500 元","headingPath":"第一章/住宿"}

                event: token
                data: {"delta":"根据制度"}

                event: token
                data: {"delta":"，住宿标准为每晚 500 元"}

                event: tool_call
                data: {"callId":"call-1","tool":"policy_search","server":"mcp-policy","arguments":{"query":"住宿标准"},"startedAt":1700000000000}

                event: tool_result
                data: {"callId":"call-1","tool":"policy_search","status":"success","durationMs":12,"summary":"命中 2 条","truncated":false}

                event: memory
                data: {"items":[{"id":"mem-1","type":"preference","key":"language","value":"中文"}]}

                event: usage
                data: {"inputTokens":40,"outputTokens":12,"cost":0}

                event: done
                data: {"finishReason":"stop","durationMs":18,"messageId":"msg-a-1","inputTokens":40,"outputTokens":12}

                """;
        RecordingSink sink = new RecordingSink();

        AgentUsage usage = client.stream(request("auto", "deep", List.of("偏好中文回答")), sink);

        assertThat(usage).isEqualTo(new AgentUsage(40, 12));
        assertThat(sink.tokens).containsExactly("根据制度", "，住宿标准为每晚 500 元");
        assertThat(sink.citations).containsExactly(new AgentCitation(
                1, "doc-1", "chunk-9", "parent-3", "差旅报销制度", 3, 0.912,
                "住宿标准为每晚 500 元", "第一章/住宿"));
        assertThat(sink.toolCalls).hasSize(1);
        assertThat(sink.toolCalls.getFirst().tool()).isEqualTo("policy_search");
        assertThat(sink.toolCalls.getFirst().arguments()).containsEntry("query", "住宿标准");
        assertThat(sink.toolResults).hasSize(1);
        assertThat(sink.toolResults.getFirst().status()).isEqualTo("success");
        assertThat(sink.memories).containsExactly(new AgentMemory("mem-1", "preference", "language", "中文"));
        assertThat(sink.usage).containsExactly(40, 12);

        assertThat(requestHeaders.get().getFirst("X-Internal-Token")).isEqualTo("local-dev-internal-token");
        assertThat(requestHeaders.get().getFirst("X-Trace-Id")).isEqualTo("trace-1");
        assertThat(requestHeaders.get().getFirst("Accept")).isEqualTo("text/event-stream");

        JsonNode body = objectMapper.readTree(requestBody.get());
        assertThat(body.path("mode").asText()).isEqualTo("deep");
        assertThat(body.path("content").asText()).isEqualTo("报销流程是什么");
        assertThat(body.path("kbIds").get(0).asText()).isEqualTo("kb-1");
        assertThat(body.path("attachmentDocIds").get(0).asText()).isEqualTo("doc-1");
        assertThat(body.path("memoryEnabled").asBoolean()).isTrue();
        assertThat(body.path("memorySnippets").get(0).asText()).isEqualTo("偏好中文回答");
        assertThat(body.path("summary").asText()).isEqualTo("此前讨论过差旅");
        assertThat(body.path("history")).hasSize(2);
        assertThat(body.path("allowedTools")).hasSize(1);
        assertThat(body.path("allowedTools").get(0).asText()).isEqualTo("weather.get_weather");
        assertThat(body.path("model").asText()).isEqualTo("deepseek-chat");
        assertThat(body.path("budget").path("contextTokens").asInt()).isEqualTo(8000);
        assertThat(body.path("deadlineAt").asLong()).isGreaterThan(System.currentTimeMillis());
    }

    @Test
    void keeps_explicit_mode_and_defaults_to_fast_without_route() throws Exception {
        status = 200;
        responseBody = "event: done\ndata: {\"finishReason\":\"stop\"}\n\n";

        AgentUsage usage = client.stream(request("fast", "deep", List.of()), new RecordingSink());
        JsonNode body = objectMapper.readTree(requestBody.get());

        assertThat(usage).isNull();
        assertThat(body.path("mode").asText()).isEqualTo("fast");
        assertThat(body.path("memoryEnabled").asBoolean()).isFalse();

        client.stream(request("auto", null, List.of()), new RecordingSink());

        assertThat(objectMapper.readTree(requestBody.get()).path("mode").asText()).isEqualTo("fast");
    }

    @Test
    void forwards_routed_model_from_request() throws Exception {
        status = 200;
        responseBody = "event: done\ndata: {\"finishReason\":\"stop\"}\n\n";

        client.stream(request("deep", "deep", List.of(), "deepseek-reasoner"), new RecordingSink());

        JsonNode body = objectMapper.readTree(requestBody.get());
        assertThat(body.path("model").asText()).isEqualTo("deepseek-reasoner");
    }

    @Test
    void maps_error_event_to_execution_failure() {
        status = 200;
        responseBody = """
                event: citation
                data: {"index":1,"docId":"doc-1","chunkId":"chunk-9","title":"制度","page":1,"score":0.5,"snippet":"片段"}

                event: error
                data: {"code":90002,"message":"模型调用超时"}

                """;

        assertThatThrownBy(() -> client.stream(request("deep", "deep", List.of()), new RecordingSink()))
                .isInstanceOf(BusinessException.class)
                .hasMessage("模型调用超时")
                .extracting(ex -> ((BusinessException) ex).getErrorCode())
                .isEqualTo(ErrorCode.AGENT_EXECUTION_FAILED);
    }

    @Test
    void maps_http_failure_to_agent_unavailable() {
        status = 503;
        responseBody = "";

        assertThatThrownBy(() -> client.stream(request("deep", "deep", List.of()), new RecordingSink()))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getErrorCode())
                .isEqualTo(ErrorCode.AGENT_UNAVAILABLE);
    }

    private AgentStreamRequest request(String mode, String route, List<String> memorySnippets) {
        return request(mode, route, memorySnippets, "deepseek-chat");
    }

    private AgentStreamRequest request(String mode, String route, List<String> memorySnippets, String model) {
        return new AgentStreamRequest(
                "req-1", "user-1", "conv-1", "msg-u-1", "msg-a-1", "报销流程是什么",
                List.of("kb-1"), mode, route, model, "trace-1", List.of("doc-1"),
                List.of("weather.get_weather"), memorySnippets, "此前讨论过差旅",
                List.of(new AgentHistoryMessage("user", "上一个问题"),
                        new AgentHistoryMessage("assistant", "上一个回答")),
                null, null, null);
    }

    private static final class RecordingSink implements AgentEventSink {

        private final List<String> tokens = new ArrayList<>();
        private final List<AgentCitation> citations = new ArrayList<>();
        private final List<AgentToolCall> toolCalls = new ArrayList<>();
        private final List<AgentToolResult> toolResults = new ArrayList<>();
        private final List<AgentMemory> memories = new ArrayList<>();
        private final List<Integer> usage = new ArrayList<>();

        @Override
        public void onToken(String delta) {
            tokens.add(delta);
        }

        @Override
        public void onCitation(AgentCitation citation) {
            citations.add(citation);
        }

        @Override
        public void onToolCall(AgentToolCall call) {
            toolCalls.add(call);
        }

        @Override
        public void onToolResult(AgentToolResult result) {
            toolResults.add(result);
        }

        @Override
        public void onUsage(int inputTokens, int outputTokens) {
            usage.add(inputTokens);
            usage.add(outputTokens);
        }

        @Override
        public void onMemory(List<AgentMemory> items) {
            memories.addAll(items);
        }
    }
}
