package com.agenthub.knowledge.agent;

import com.agenthub.config.AppProperties;
import com.agenthub.knowledge.vo.RetrievalDebugVO;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 调用 Python 智能面 RAG 内部接口（docs/05 §13.3、§13.4）。
 */
@Component
@ConditionalOnProperty(prefix = "agenthub.agent", name = "rag-enabled", havingValue = "true")
public class HttpAgentRagClient implements AgentRagClient {

    private static final Logger log = LoggerFactory.getLogger(HttpAgentRagClient.class);
    private static final String DEBUG_PATH = "/internal/v1/retrieval/debug";
    private static final String INDEX_PATH = "/internal/v1/ingest/index";

    private final RestClient restClient;
    private final RestClient indexClient;
    private final ObjectMapper objectMapper;

    @Autowired
    public HttpAgentRagClient(AppProperties properties, ObjectMapper objectMapper) {
        this(buildBuilder(properties, properties.agent().ragTimeout()),
                buildBuilder(properties, properties.agent().ragIndexTimeout()),
                objectMapper);
    }

    HttpAgentRagClient(RestClient.Builder builder, ObjectMapper objectMapper) {
        this(builder, builder, objectMapper);
    }

    HttpAgentRagClient(RestClient.Builder builder, RestClient.Builder indexBuilder, ObjectMapper objectMapper) {
        this.restClient = builder.build();
        this.indexClient = indexBuilder.build();
        this.objectMapper = objectMapper;
    }

    private static RestClient.Builder buildBuilder(AppProperties properties, java.time.Duration timeout) {
        AppProperties.Agent agent = properties.agent();
        int timeoutMillis = (int) timeout.toMillis();
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(Math.min(1000, timeoutMillis));
        factory.setReadTimeout(timeoutMillis);
        return RestClient.builder()
                .baseUrl(agent.baseUrl())
                .requestFactory(factory)
                .defaultHeader("X-Internal-Token", agent.internalToken());
    }

    @Override
    public RetrievalDebugVO debug(RetrievalQuery query) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("traceId", query.traceId());
        body.put("userId", query.userId());
        body.put("kbIds", query.kbIds());
        body.put("query", query.query());
        body.put("topK", query.topK());

        JsonNode data = post(DEBUG_PATH, body, query.traceId());
        try {
            RetrievalDebugVO result = objectMapper.convertValue(data, RetrievalDebugVO.class);
            log.info("智能面召回完成 kbCount={} dense={} sparse={} fused={} reranked={}",
                    query.kbIds().size(),
                    result.dense() == null ? 0 : result.dense().size(),
                    result.sparse() == null ? 0 : result.sparse().size(),
                    result.fused() == null ? 0 : result.fused().size(),
                    result.reranked() == null ? 0 : result.reranked().size());
            return result;
        } catch (IllegalArgumentException ex) {
            throw new AgentRagException("智能面召回返回结构不合法: " + ex.getMessage(), ex);
        }
    }

    @Override
    public IndexResult index(String docId, String kbId, int indexVersion, String traceId) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("traceId", traceId);
        body.put("docId", docId);
        body.put("kbId", kbId);
        body.put("indexVersion", indexVersion);

        JsonNode data = post(indexClient, INDEX_PATH, body, traceId);
        int chunkCount = data.path("chunkCount").asInt(0);
        String collection = data.path("collection").asText("");
        log.info("智能面入库索引完成 docId={} version={} chunks={} collection={}",
                docId, indexVersion, chunkCount, collection);
        return new IndexResult(chunkCount, collection);
    }

    private JsonNode post(String path, Map<String, Object> body, String traceId) {
        return post(restClient, path, body, traceId);
    }

    private JsonNode post(RestClient client, String path, Map<String, Object> body, String traceId) {
        try {
            RestClient.RequestBodySpec spec = client.post()
                    .uri(path)
                    .contentType(MediaType.APPLICATION_JSON);
            if (StringUtils.hasText(traceId)) {
                spec = spec.header("X-Trace-Id", traceId);
            }
            String raw = spec.body(body).retrieve().body(String.class);
            if (!StringUtils.hasText(raw)) {
                throw new AgentRagException("智能面 RAG 接口返回为空");
            }
            JsonNode root = objectMapper.readTree(raw);
            int code = root.path("code").asInt(-1);
            if (code != 0) {
                throw new AgentRagException(
                        "智能面 RAG 接口错误码 " + code + ": " + root.path("message").asText(""));
            }
            return root.path("data");
        } catch (RestClientException | java.io.IOException ex) {
            throw new AgentRagException("调用智能面 RAG 接口失败: " + ex.getMessage(), ex);
        }
    }
}
