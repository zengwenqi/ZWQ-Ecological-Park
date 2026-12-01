package com.agenthub.knowledge.agent;

import com.agenthub.knowledge.vo.RetrievalDebugVO;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.jsonPath;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

class HttpAgentRagClientTest {

    private static final String DEBUG_URL = "http://127.0.0.1:8000/internal/v1/retrieval/debug";
    private static final String INDEX_URL = "http://127.0.0.1:8000/internal/v1/ingest/index";

    private final RestClient.Builder builder = RestClient.builder().baseUrl("http://127.0.0.1:8000");
    private final MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
    private final HttpAgentRagClient client = new HttpAgentRagClient(builder, new ObjectMapper());

    @Test
    void parses_debug_response() {
        server.expect(requestTo(DEBUG_URL))
                .andExpect(method(HttpMethod.POST))
                .andExpect(header("X-Trace-Id", "trace-rag-1"))
                .andExpect(jsonPath("$.query").value("住宿标准"))
                .andExpect(jsonPath("$.kbIds[0]").value("kb-1"))
                .andExpect(jsonPath("$.topK").value(5))
                .andRespond(withSuccess("""
                        {"code":0,"message":"ok","data":{
                          "rewritten":"住宿标准",
                          "dense":[{"chunkId":"c1","docId":"d1","score":0.82,"snippet":"住宿标准"}],
                          "sparse":[{"chunkId":"c1","docId":"d1","score":12.4,"snippet":"住宿标准"}],
                          "fused":[{"chunkId":"c1","rrf":0.032,"denseRank":1,"sparseRank":1}],
                          "reranked":[{"chunkId":"c1","score":0.91,"snippet":"住宿标准","title":"员工手册","page":3}],
                          "timings":{"rewrite":0,"dense":5,"sparse":3,"fusion":1,"rerank":8,"pack":1},
                          "degraded":[]
                        }}
                        """, MediaType.APPLICATION_JSON));

        RetrievalDebugVO result = client.debug(
                new RetrievalQuery("trace-rag-1", "user-1", List.of("kb-1"), "住宿标准", 5));

        assertThat(result.rewritten()).isEqualTo("住宿标准");
        assertThat(result.dense()).hasSize(1);
        assertThat(result.reranked().get(0).title()).isEqualTo("员工手册");
        assertThat(result.reranked().get(0).page()).isEqualTo(3);
        assertThat(result.timings().rerank()).isEqualTo(8);
        server.verify();
    }

    @Test
    void parses_index_response() {
        server.expect(requestTo(INDEX_URL))
                .andExpect(method(HttpMethod.POST))
                .andExpect(jsonPath("$.docId").value("doc-1"))
                .andExpect(jsonPath("$.indexVersion").value(3))
                .andRespond(withSuccess("""
                        {"code":0,"message":"ok","data":{"docId":"doc-1","kbId":"kb-1",
                        "indexVersion":3,"chunkCount":12,"collection":"kb_kb-1_v3"}}
                        """, MediaType.APPLICATION_JSON));

        AgentRagClient.IndexResult result = client.index("doc-1", "kb-1", 3, "trace-1");

        assertThat(result.chunkCount()).isEqualTo(12);
        assertThat(result.collection()).isEqualTo("kb_kb-1_v3");
        server.verify();
    }

    @Test
    void rejects_business_error_code() {
        server.expect(requestTo(INDEX_URL))
                .andRespond(withSuccess("""
                        {"code":30013,"message":"向量化失败","data":null}
                        """, MediaType.APPLICATION_JSON));

        assertThatThrownBy(() -> client.index("doc-1", "kb-1", 3, null))
                .isInstanceOf(AgentRagException.class)
                .hasMessageContaining("30013");
        server.verify();
    }
}
