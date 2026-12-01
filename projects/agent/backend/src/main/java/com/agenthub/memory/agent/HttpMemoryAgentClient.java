package com.agenthub.memory.agent;

import com.agenthub.common.api.Result;
import com.agenthub.common.util.Ulid;
import com.agenthub.config.AppProperties;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import org.springframework.web.client.RestClient;

import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 调用 Python 智能面记忆接口：I-08 会话摘要、I-09 记忆抽取、I-10/I-11 删除与清空（05 §13.5）。
 *
 * <p>都属于 Java 侧的旁路能力：失败时返回不可用结果，由
 * {@code ContextWindowService} / {@code MemoryService} 回退本地逻辑并分别记录
 * {@code 20014} / {@code 50006}。固定 HTTP/1.1，规避 uvicorn 的 h2c 升级丢失请求体。</p>
 */
@Component
public class HttpMemoryAgentClient {

    private static final Logger log = LoggerFactory.getLogger(HttpMemoryAgentClient.class);
    private static final String SUMMARY_PATH = "/internal/v1/memory/summary";
    private static final String EXTRACT_PATH = "/internal/v1/memory/extract";
    private static final String ITEMS_PATH = "/internal/v1/memory/items";
    private static final int CONNECT_TIMEOUT_MS = 1000;
    private static final Duration DEFAULT_SUMMARY_TIMEOUT = Duration.ofSeconds(30);
    private static final Duration MANAGE_TIMEOUT = Duration.ofSeconds(10);
    private static final String SUMMARY_ERROR_CODE = "20014";
    private static final String EXTRACT_ERROR_CODE = "50006";
    private static final String MANAGE_ERROR_CODE = "50006";
    /** Python 侧「记忆不存在或不属于当前用户」，对应 Java 50003。 */
    public static final String NOT_FOUND_ERROR_CODE = "50003";
    private static final int MAX_TOKENS_MIN = 50;
    private static final int MAX_TOKENS_MAX = 2000;
    private static final int MESSAGE_IDS_MAX = 50;

    private final RestClient restClient;
    private final RestClient extractRestClient;
    private final RestClient manageRestClient;
    private final ObjectMapper objectMapper;

    @Autowired
    public HttpMemoryAgentClient(AppProperties properties, ObjectMapper objectMapper) {
        this(buildRestClient(properties, true), buildRestClient(properties, false),
                buildManageRestClient(properties), objectMapper);
    }

    HttpMemoryAgentClient(RestClient restClient, ObjectMapper objectMapper) {
        this(restClient, restClient, restClient, objectMapper);
    }

    HttpMemoryAgentClient(RestClient restClient, RestClient extractRestClient, ObjectMapper objectMapper) {
        this(restClient, extractRestClient, restClient, objectMapper);
    }

    HttpMemoryAgentClient(RestClient restClient, RestClient extractRestClient, RestClient manageRestClient,
                          ObjectMapper objectMapper) {
        this.restClient = restClient;
        this.extractRestClient = extractRestClient;
        this.manageRestClient = manageRestClient;
        this.objectMapper = objectMapper;
    }

    /**
     * I-08：把 {@code fromMessageId~toMessageId} 区间的消息压成滚动摘要，Python 自行读取会话消息。
     *
     * @param previousSummary 上一次摘要，用于增量合并，可为空
     * @param maxTokens       摘要 token 上限，契约范围 50~2000
     */
    public SummaryResult summarize(String userId,
                                   String conversationId,
                                   String fromMessageId,
                                   String toMessageId,
                                   String previousSummary,
                                   int maxTokens) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("traceId", currentTraceId());
        body.put("userId", userId);
        body.put("conversationId", conversationId);
        body.put("fromMessageId", fromMessageId);
        body.put("toMessageId", toMessageId);
        if (StringUtils.hasText(previousSummary)) {
            body.put("previousSummary", previousSummary);
        }
        body.put("maxTokens", Math.max(MAX_TOKENS_MIN, Math.min(MAX_TOKENS_MAX, maxTokens)));
        try {
            String raw = restClient.post()
                    .uri(SUMMARY_PATH)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(body)
                    .retrieve()
                    .body(String.class);
            if (!StringUtils.hasText(raw)) {
                log.warn("会话摘要响应为空 conversationId={}", conversationId);
                return failed();
            }
            JsonNode root = objectMapper.readTree(raw);
            int code = root.path("code").asInt(-1);
            if (code != 0) {
                log.warn("会话摘要失败 conversationId={} code={} message={}",
                        conversationId, code, root.path("message").asText(""));
                return new SummaryResult(false, null, 0, 0, null, null, false, String.valueOf(code));
            }
            JsonNode data = root.path("data");
            String summary = data.path("summary").asText("");
            if (!StringUtils.hasText(summary)) {
                log.warn("会话摘要内容为空 conversationId={}", conversationId);
                return failed();
            }
            SummaryResult result = new SummaryResult(
                    true,
                    summary,
                    data.path("tokensIn").asInt(0),
                    data.path("tokensOut").asInt(0),
                    textOrNull(data.path("coversUpToMessageId")),
                    textOrNull(data.path("model")),
                    data.path("truncated").asBoolean(false),
                    null);
            log.info("会话摘要完成 conversationId={} tokensIn={} tokensOut={} coversUpTo={}",
                    conversationId, result.tokensIn(), result.tokensOut(), result.coversUpToMessageId());
            return result;
        } catch (Exception ex) {
            log.warn("会话摘要调用失败 conversationId={}: {}", conversationId, ex.getMessage());
            return failed();
        }
    }

    /**
     * I-09：让 Python 从指定消息中抽取长期记忆并直接写入 {@code memory_item} 与向量库。
     *
     * <p>Python 负责去重、合并与上限淘汰，Java 在成功时不再重复落库；
     * 失败返回不可用结果，由调用方回退本地规则抽取。</p>
     *
     * @param messageIds    本轮参与抽取的消息 ID，契约 1~50 条
     * @param minConfidence 置信度门槛，契约默认 0.60
     */
    public ExtractResult extract(String userId,
                                 String conversationId,
                                 List<String> messageIds,
                                 double minConfidence) {
        if (messageIds == null || messageIds.isEmpty()) {
            return extractFailed();
        }
        List<String> ids = messageIds.size() > MESSAGE_IDS_MAX
                ? new ArrayList<>(messageIds.subList(0, MESSAGE_IDS_MAX))
                : new ArrayList<>(messageIds);
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("traceId", currentTraceId());
        body.put("userId", userId);
        body.put("conversationId", conversationId);
        body.put("messageIds", ids);
        body.put("minConfidence", Math.max(0D, Math.min(1D, minConfidence)));
        try {
            String raw = extractRestClient.post()
                    .uri(EXTRACT_PATH)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(body)
                    .retrieve()
                    .body(String.class);
            if (!StringUtils.hasText(raw)) {
                log.warn("记忆抽取响应为空 conversationId={}", conversationId);
                return extractFailed();
            }
            JsonNode root = objectMapper.readTree(raw);
            int code = root.path("code").asInt(-1);
            if (code != 0) {
                log.warn("记忆抽取失败 conversationId={} code={} message={}",
                        conversationId, code, root.path("message").asText(""));
                return new ExtractResult(false, 0, 0, 0, List.of(), String.valueOf(code));
            }
            JsonNode data = root.path("data");
            List<ExtractedItem> items = new ArrayList<>();
            for (JsonNode node : data.path("items")) {
                items.add(new ExtractedItem(
                        textOrNull(node.path("id")),
                        node.path("type").asText(""),
                        node.path("key").asText(""),
                        node.path("value").asText(""),
                        node.path("confidence").asDouble(0D)));
            }
            ExtractResult result = new ExtractResult(true,
                    data.path("created").asInt(0),
                    data.path("merged").asInt(0),
                    data.path("skipped").asInt(0),
                    items,
                    null);
            log.info("记忆抽取完成 userId={} conversationId={} created={} merged={} skipped={}",
                    userId, conversationId, result.created(), result.merged(), result.skipped());
            return result;
        } catch (Exception ex) {
            log.warn("记忆抽取调用失败 conversationId={}: {}", conversationId, ex.getMessage());
            return extractFailed();
        }
    }

    /**
     * I-10：单条删除，Python 校验归属后物理删除 MySQL 行与向量点（05 §13.5）。
     *
     * @return 成功时 {@code deleted=1}；越权或不存在返回 {@link #NOT_FOUND_ERROR_CODE}
     */
    public ManageResult deleteItem(String userId, String memoryId) {
        try {
            String raw = manageRestClient.delete()
                    .uri(uriBuilder -> uriBuilder.path(ITEMS_PATH + "/{id}")
                            .queryParam("userId", userId)
                            .build(memoryId))
                    .retrieve()
                    .body(String.class);
            if (!StringUtils.hasText(raw)) {
                log.info("记忆删除完成 userId={} memoryId={}", userId, memoryId);
                return new ManageResult(true, 1, null);
            }
            JsonNode root = objectMapper.readTree(raw);
            int code = root.path("code").asInt(-1);
            if (code != 0) {
                log.warn("记忆删除失败 userId={} memoryId={} code={} message={}",
                        userId, memoryId, code, root.path("message").asText(""));
                return new ManageResult(false, 0, String.valueOf(code));
            }
            return new ManageResult(true, 1, null);
        } catch (Exception ex) {
            log.warn("记忆删除调用失败 memoryId={}: {}", memoryId, ex.getMessage());
            return new ManageResult(false, 0, MANAGE_ERROR_CODE);
        }
    }

    /**
     * I-11：清空当前用户全部记忆，Python 返回物理删除条数；重复清空返回 0。
     */
    public ManageResult clearItems(String userId) {
        try {
            String raw = manageRestClient.delete()
                    .uri(uriBuilder -> uriBuilder.path(ITEMS_PATH)
                            .queryParam("userId", userId)
                            .build())
                    .retrieve()
                    .body(String.class);
            if (!StringUtils.hasText(raw)) {
                log.warn("记忆清空响应为空 userId={}", userId);
                return new ManageResult(false, 0, MANAGE_ERROR_CODE);
            }
            JsonNode root = objectMapper.readTree(raw);
            int code = root.path("code").asInt(-1);
            if (code != 0) {
                log.warn("记忆清空失败 userId={} code={} message={}",
                        userId, code, root.path("message").asText(""));
                return new ManageResult(false, 0, String.valueOf(code));
            }
            int deleted = root.path("data").path("deleted").asInt(0);
            log.info("记忆清空完成 userId={} deleted={}", userId, deleted);
            return new ManageResult(true, deleted, null);
        } catch (Exception ex) {
            log.warn("记忆清空调用失败 userId={}: {}", userId, ex.getMessage());
            return new ManageResult(false, 0, MANAGE_ERROR_CODE);
        }
    }

    private static SummaryResult failed() {
        return new SummaryResult(false, null, 0, 0, null, null, false, SUMMARY_ERROR_CODE);
    }

    private static ExtractResult extractFailed() {
        return new ExtractResult(false, 0, 0, 0, List.of(), EXTRACT_ERROR_CODE);
    }

    private static String textOrNull(JsonNode node) {
        return node == null || node.isMissingNode() || node.isNull() ? null : node.asText(null);
    }

    private static String currentTraceId() {
        String traceId = MDC.get(Result.TRACE_ID_MDC_KEY);
        return StringUtils.hasText(traceId) ? traceId : Ulid.generate();
    }

    private static RestClient buildRestClient(AppProperties properties, boolean summary) {
        AppProperties.Agent agent = properties.agent();
        AppProperties.Agent.Context context = agent == null ? null : agent.context();
        AppProperties.Agent.Memory memory = agent == null ? null : agent.memory();
        Duration configured = summary
                ? (context == null ? null : context.summaryTimeout())
                : (memory == null ? null : memory.extractTimeout());
        Duration readTimeout = configured == null ? DEFAULT_SUMMARY_TIMEOUT : configured;
        return build(agent, readTimeout);
    }

    /**
     * I-10/I-11 共用客户端：读超时固定 10s，同时覆盖契约中 I-10 的 5s 与 I-11 的 10s。
     */
    private static RestClient buildManageRestClient(AppProperties properties) {
        AppProperties.Agent agent = properties.agent();
        return build(agent, MANAGE_TIMEOUT);
    }

    private static RestClient build(AppProperties.Agent agent, Duration readTimeout) {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(CONNECT_TIMEOUT_MS);
        factory.setReadTimeout((int) readTimeout.toMillis());
        return RestClient.builder()
                .baseUrl(agent.baseUrl())
                .requestFactory(factory)
                .defaultHeader("X-Internal-Token", agent.internalToken())
                .build();
    }

    /**
     * @param success            是否成功生成摘要
     * @param summary            摘要文本，失败为 null
     * @param coversUpToMessageId Python 声明的水位消息 ID
     * @param model              实际使用的模型
     * @param truncated          是否因超长被截断
     * @param errorCode          失败错误码，成功为 null
     */
    public record SummaryResult(boolean success,
                                String summary,
                                int tokensIn,
                                int tokensOut,
                                String coversUpToMessageId,
                                String model,
                                boolean truncated,
                                String errorCode) {
    }

    /**
     * 单条抽取结果，字段与 05 §13.5 的 {@code items} 对齐。
     */
    public record ExtractedItem(String id, String type, String key, String value, double confidence) {
    }

    /**
     * @param success    抽取是否成功，成功时 Python 已完成落库与去重
     * @param created    新建条数
     * @param merged     合并条数
     * @param skipped    跳过条数（低置信度或消息缺失）
     * @param items      本次写入或合并后的记忆条目
     * @param errorCode  失败错误码，成功为 null
     */
    public record ExtractResult(boolean success,
                                int created,
                                int merged,
                                int skipped,
                                List<ExtractedItem> items,
                                String errorCode) {
    }

    /**
     * I-10/I-11 结果。
     *
     * @param success   是否成功执行物理删除
     * @param deleted   删除条数，单条删除成功固定为 1
     * @param errorCode 失败错误码，成功为 null
     */
    public record ManageResult(boolean success, int deleted, String errorCode) {
    }
}
