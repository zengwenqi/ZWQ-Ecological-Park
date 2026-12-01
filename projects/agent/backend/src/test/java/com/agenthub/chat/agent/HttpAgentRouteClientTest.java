package com.agenthub.chat.agent;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.jsonPath;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

class HttpAgentRouteClientTest {

    private static final String URL = "http://127.0.0.1:8000/internal/v1/route";

    private final RestClient.Builder builder = RestClient.builder().baseUrl("http://127.0.0.1:8000");
    private final MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
    private final HttpAgentRouteClient client = new HttpAgentRouteClient(builder, new ObjectMapper());

    @Test
    void parses_successful_route_response() {
        server.expect(requestTo(URL))
                .andExpect(method(HttpMethod.POST))
                .andExpect(header("X-Trace-Id", "trace-1"))
                .andExpect(jsonPath("$.question").value("退款流程是什么"))
                .andExpect(jsonPath("$.hasKbSelection").value(false))
                .andExpect(jsonPath("$.allowedToolCount").value(3))
                .andRespond(withSuccess("""
                        {"code":0,"message":"ok","data":{"route":"deep","intent":"knowledge_qa",
                        "confidence":0.91,"reason":"classifier","cacheHit":true,"latencyMs":3}}
                        """, MediaType.APPLICATION_JSON));

        AgentRouteDecision decision = client.decide(
                new AgentRouteQuery("退款流程是什么", false, 0, 3, "trace-1"));

        assertThat(decision.route()).isEqualTo("deep");
        assertThat(decision.reason()).isEqualTo("classifier");
        assertThat(decision.confidence()).isEqualTo(0.91);
        assertThat(decision.cacheHit()).isTrue();
        assertThat(decision.latencyMs()).isEqualTo(3);
        server.verify();
    }

    @Test
    void rejects_business_error_code() {
        server.expect(requestTo(URL))
                .andRespond(withSuccess("""
                        {"code":90008,"message":"内部令牌无效","data":null}
                        """, MediaType.APPLICATION_JSON));

        assertThatThrownBy(() -> client.decide(
                new AgentRouteQuery("你好", false, 0, 0, null)))
                .isInstanceOf(AgentRouteException.class)
                .hasMessageContaining("90008");
        server.verify();
    }

    @Test
    void rejects_unknown_route_value() {
        server.expect(requestTo(URL))
                .andRespond(withSuccess("""
                        {"code":0,"data":{"route":"slow","reason":"classifier","confidence":0.8}}
                        """, MediaType.APPLICATION_JSON));

        assertThatThrownBy(() -> client.decide(
                new AgentRouteQuery("你好", false, 0, 0, null)))
                .isInstanceOf(AgentRouteException.class)
                .hasMessageContaining("未知 route");
        server.verify();
    }

    @Test
    void wraps_http_failure_as_route_exception() {
        server.expect(requestTo(URL))
                .andRespond(withStatus(HttpStatus.SERVICE_UNAVAILABLE));

        assertThatThrownBy(() -> client.decide(
                new AgentRouteQuery("你好", false, 0, 0, null)))
                .isInstanceOf(AgentRouteException.class);
        server.verify();
    }
}
