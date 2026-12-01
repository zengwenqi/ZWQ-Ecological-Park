package com.agenthub.eval.agent;

import com.agenthub.common.error.BusinessException;
import com.agenthub.common.error.ErrorCode;
import com.agenthub.config.AppProperties;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 调用 Python 智能面评测内部接口（05 §13.7 I-15~I-18）。
 *
 * <p>{@code agenthub.agent.mock-enabled=false} 时由
 * {@link com.agenthub.eval.service.EvalRunService} 使用：运行与结果由 Python 写入，
 * Java 只负责发起、取消、重跑失败与展示。固定使用 HTTP/1.1，规避 uvicorn 的 h2c 升级问题。</p>
 */
@Component
public class HttpEvalAgentClient {

    private static final Logger log = LoggerFactory.getLogger(HttpEvalAgentClient.class);
    private static final String CREATE_PATH = "/internal/v1/eval/runs";
    private static final String CANCEL_PATH = "/internal/v1/eval/runs/%s/cancel";
    private static final String RETRY_PATH = "/internal/v1/eval/runs/%s/retry-failed";
    private static final int CONNECT_TIMEOUT_MS = 2000;
    private static final int READ_TIMEOUT_MS = 10000;

    private final RestClient restClient;
    private final ObjectMapper objectMapper;

    @Autowired
    public HttpEvalAgentClient(AppProperties properties, ObjectMapper objectMapper) {
        this(buildBuilder(properties), objectMapper);
    }

    HttpEvalAgentClient(RestClient.Builder builder, ObjectMapper objectMapper) {
        this.restClient = builder.build();
        this.objectMapper = objectMapper;
    }

    private static RestClient.Builder buildBuilder(AppProperties properties) {
        AppProperties.Agent agent = properties.agent();
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(CONNECT_TIMEOUT_MS);
        factory.setReadTimeout(READ_TIMEOUT_MS);
        return RestClient.builder()
                .baseUrl(agent.baseUrl())
                .requestFactory(factory)
                .defaultHeader("X-Internal-Token", agent.internalToken());
    }

    /**
     * I-15 发起评测：{@code runId} 由 Java 生成，Python 负责建运行并后台调度。
     */
    public RunCreated createRun(String runId,
                                String datasetId,
                                String userId,
                                String name,
                                Map<String, Object> config,
                                String traceId) {
        Map<String, Object> body = new LinkedHashMap<>();
        if (StringUtils.hasText(traceId)) {
            body.put("traceId", traceId);
        }
        body.put("userId", userId);
        body.put("runId", runId);
        body.put("datasetId", datasetId);
        body.put("name", name == null ? "" : name);
        body.put("config", config == null ? Map.of() : config);

        JsonNode data = post(CREATE_PATH, body, traceId);
        RunCreated created = new RunCreated(
                data.path("runId").asText(runId),
                data.path("datasetId").asText(datasetId),
                data.path("status").asText("pending"),
                data.path("total").asInt(0));
        log.info("智能面评测已受理 runId={} datasetId={} total={}",
                created.runId(), created.datasetId(), created.total());
        return created;
    }

    /**
     * I-17 取消运行；运行状态由 Python 置为 cancelled。
     */
    public void cancel(String runId) {
        post(CANCEL_PATH.formatted(runId), null, null);
        log.info("智能面评测已取消 runId={}", runId);
    }

    /**
     * I-18 重跑失败用例：{@code newRunId} 由 Java 生成，Python 复制原配置并只执行失败用例。
     *
     * <p>{@code modelRuntime} 为模型网关参数（含解密后的密钥），不落库，
     * 每次重跑都必须重新下发。</p>
     */
    public RetryResult retryFailed(String sourceRunId,
                                   String newRunId,
                                   String traceId,
                                   Map<String, Object> modelRuntime) {
        Map<String, Object> body = new LinkedHashMap<>();
        if (StringUtils.hasText(traceId)) {
            body.put("traceId", traceId);
        }
        body.put("newRunId", newRunId);
        if (modelRuntime != null && !modelRuntime.isEmpty()) {
            body.put("modelRuntime", modelRuntime);
        }

        JsonNode data = post(RETRY_PATH.formatted(sourceRunId), body, traceId);
        RetryResult result = new RetryResult(
                data.path("newRunId").asText(newRunId),
                data.path("total").asInt(0),
                data.path("status").asText("pending"));
        log.info("智能面评测重跑已受理 sourceRunId={} newRunId={} total={}",
                sourceRunId, result.newRunId(), result.total());
        return result;
    }

    private JsonNode post(String path, Map<String, Object> body, String traceId) {
        try {
            RestClient.RequestBodySpec spec = restClient.post()
                    .uri(path)
                    .contentType(MediaType.APPLICATION_JSON);
            if (StringUtils.hasText(traceId)) {
                spec = spec.header("X-Trace-Id", traceId);
            }
            String raw = body == null
                    ? spec.retrieve().body(String.class)
                    : spec.body(body).retrieve().body(String.class);
            return data(raw);
        } catch (RestClientException ex) {
            log.warn("智能面评测接口不可用 path={}: {}", path, ex.getMessage());
            throw new BusinessException(ErrorCode.AGENT_UNAVAILABLE, "智能面评测服务不可用");
        }
    }

    private JsonNode data(String raw) {
        if (!StringUtils.hasText(raw)) {
            throw new BusinessException(ErrorCode.AGENT_EXECUTION_FAILED, "智能面评测接口返回为空");
        }
        JsonNode root;
        try {
            root = objectMapper.readTree(raw);
        } catch (JsonProcessingException ex) {
            throw new BusinessException(ErrorCode.AGENT_EXECUTION_FAILED, "智能面评测响应解析失败");
        }
        int code = root.path("code").asInt(-1);
        if (code != 0) {
            String message = root.path("message").asText("");
            throw new BusinessException(mapError(code),
                    StringUtils.hasText(message) ? message : "智能面评测接口错误码 " + code);
        }
        return root.path("data");
    }

    private static ErrorCode mapError(int code) {
        return switch (code) {
            case 60002 -> ErrorCode.EVAL_DATASET_EMPTY;
            case 60004 -> ErrorCode.EVAL_STATE_INVALID;
            case 60007 -> ErrorCode.EVAL_CONFIG_INVALID;
            case 60010 -> ErrorCode.EVAL_CONCURRENCY_LIMIT;
            default -> ErrorCode.AGENT_EXECUTION_FAILED;
        };
    }

    /**
     * @param total Python 实际入队的用例数
     */
    public record RunCreated(String runId, String datasetId, String status, int total) {
    }

    /**
     * @param newRunId 重跑运行 ID，由 Java 生成并回传
     * @param total    需要重跑的失败用例数
     */
    public record RetryResult(String newRunId, int total, String status) {
    }
}
