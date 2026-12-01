package com.agenthub.workflow.service;

import com.agenthub.attachment.entity.Document;
import com.agenthub.attachment.mapper.DocumentMapper;
import com.agenthub.auth.security.AuthPrincipal;
import com.agenthub.chat.stream.ClientGoneException;
import com.agenthub.chat.stream.SseEventWriter;
import com.agenthub.chat.stream.SsePayloads;
import com.agenthub.common.api.Result;
import com.agenthub.common.error.BusinessException;
import com.agenthub.common.error.ErrorCode;
import com.agenthub.common.idempotency.IdempotencyService;
import com.agenthub.common.util.TokenEstimator;
import com.agenthub.common.util.Ulid;
import com.agenthub.config.AppProperties;
import com.agenthub.knowledge.entity.ChunkMeta;
import com.agenthub.knowledge.mapper.ChunkMetaMapper;
import com.agenthub.knowledge.service.KnowledgeBaseService;
import com.agenthub.prompt.service.PromptService;
import com.agenthub.tool.service.AuditLogService;
import com.agenthub.tool.service.ToolAccessService;
import com.agenthub.workflow.agent.HttpWorkflowAgentClient;
import com.agenthub.workflow.dag.DagDefinition;
import com.agenthub.workflow.dag.DagEdge;
import com.agenthub.workflow.dag.DagNode;
import com.agenthub.workflow.dag.DagValidator;
import com.agenthub.workflow.dag.ValidationResult;
import com.agenthub.workflow.dto.RerunWorkflowRequest;
import com.agenthub.workflow.dto.RunWorkflowRequest;
import com.agenthub.workflow.entity.Workflow;
import com.agenthub.workflow.entity.WorkflowNodeRun;
import com.agenthub.workflow.entity.WorkflowRun;
import com.agenthub.workflow.mapper.WorkflowNodeRunMapper;
import com.agenthub.workflow.mapper.WorkflowRunMapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import org.springframework.web.context.request.RequestAttributes;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.time.Duration;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 工作流本地执行引擎，接口见 05 §12.7 W-08/W-12，事件见 §11.11。
 *
 * <p>本地 Mock 模式下由 Java 执行 DAG：LLM 节点模拟流式输出，
 * 工具节点校验授权后返回占位结果，检索节点基于 {@code chunk_meta} 做关键词召回，
 * 条件节点驱动分支。事件序列与真实链路一致：{@code start → workflow_node × N → token → usage → done}。</p>
 *
 * <p>{@code agenthub.agent.mock-enabled=false} 时改用 Python 智能面执行（05 §13.8 I-19/I-21）：
 * 运行与节点记录、快照与重跑全部由 Python 负责，Java 只转发事件并补发通知；否则仍走本地执行器。</p>
 *
 * <p>契约中 {@code workflow_run} / {@code workflow_node_run} 由 Python 写入，本地 Mock 模式下由 Java 写入。</p>
 */
@Service
public class WorkflowExecutionService {

    private static final Logger log = LoggerFactory.getLogger(WorkflowExecutionService.class);

    private static final long MAX_TOTAL_MS = 300_000L;
    private static final long EMITTER_TIMEOUT_MS = MAX_TOTAL_MS + 10_000L;
    private static final int RERUN_MAX_ATTEMPTS = 4;
    private static final Duration SNAPSHOT_TTL = Duration.ofHours(24);
    private static final int DIGEST_MAX = 2048;
    private static final int DIGEST_HALF = 1024;
    private static final int PAYLOAD_MAX = 16_384;
    private static final String TRUNCATED_MARK = "…[截断";
    private static final int MAX_CHUNKS = 200;
    private static final int SNIPPET_LENGTH = 120;
    private static final String DEFAULT_LLM_PROMPT = "请完成「{{nodeName}}」节点任务。\n输入：{{input}}\n上游：{{context}}";
    private static final Pattern VARIABLE = Pattern.compile("\\{\\{\\s*([^{}]+?)\\s*}}");

    private final WorkflowService workflowService;
    private final WorkflowRunMapper runMapper;
    private final WorkflowNodeRunMapper nodeRunMapper;
    private final DagValidator dagValidator;
    private final ToolAccessService toolAccessService;
    private final PromptService promptService;
    private final KnowledgeBaseService knowledgeBaseService;
    private final ChunkMetaMapper chunkMetaMapper;
    private final DocumentMapper documentMapper;
    private final AuditLogService auditLogService;
    private final IdempotencyService idempotencyService;
    private final AppProperties properties;
    private final ExecutorService streamExecutor;
    private final ScheduledExecutorService heartbeatScheduler;
    private final ObjectMapper objectMapper;
    private final com.agenthub.notification.NotificationService notificationService;
    private final HttpWorkflowAgentClient agentClient;

    public WorkflowExecutionService(WorkflowService workflowService,
                                    WorkflowRunMapper runMapper,
                                    WorkflowNodeRunMapper nodeRunMapper,
                                    DagValidator dagValidator,
                                    ToolAccessService toolAccessService,
                                    PromptService promptService,
                                    KnowledgeBaseService knowledgeBaseService,
                                    ChunkMetaMapper chunkMetaMapper,
                                    DocumentMapper documentMapper,
                                    AuditLogService auditLogService,
                                    IdempotencyService idempotencyService,
                                    AppProperties properties,
                                    @Qualifier("chatStreamExecutor") ExecutorService streamExecutor,
                                    @Qualifier("chatHeartbeatScheduler") ScheduledExecutorService heartbeatScheduler,
                                    ObjectMapper objectMapper,
                                    com.agenthub.notification.NotificationService notificationService,
                                    HttpWorkflowAgentClient agentClient) {
        this.workflowService = workflowService;
        this.runMapper = runMapper;
        this.nodeRunMapper = nodeRunMapper;
        this.dagValidator = dagValidator;
        this.toolAccessService = toolAccessService;
        this.promptService = promptService;
        this.knowledgeBaseService = knowledgeBaseService;
        this.chunkMetaMapper = chunkMetaMapper;
        this.documentMapper = documentMapper;
        this.auditLogService = auditLogService;
        this.idempotencyService = idempotencyService;
        this.properties = properties;
        this.streamExecutor = streamExecutor;
        this.heartbeatScheduler = heartbeatScheduler;
        this.objectMapper = objectMapper;
        this.notificationService = notificationService;
        this.agentClient = agentClient;
    }

    private boolean remoteExecution() {
        return !properties.agent().mockEnabled();
    }

    public SseEmitter run(AuthPrincipal principal,
                          String workflowId,
                          RunWorkflowRequest request,
                          String requestId,
                          String traceId) {
        Workflow workflow = workflowService.requireOwned(principal, workflowId);
        DagDefinition dag = workflowService.parseDag(workflow.getDagJson());
        requireValidDag(dag, principal);
        if (request != null && request.version() != null && !request.version().equals(workflow.getVersion())) {
            throw new BusinessException(ErrorCode.WORKFLOW_DEFINITION_MISMATCH);
        }
        ensureNoRunning(workflowId);

        Map<String, Object> inputs = request == null || request.inputs() == null
                ? Map.of() : request.inputs();
        // 幂等：同一 X-Request-Id 与相同工作流/输入直接重放首次帧，不再创建新运行
        String idemHash = StringUtils.hasText(requestId)
                ? idempotencyService.hash("workflow|" + workflowId + "|" + workflow.getVersion() + "|" + inputs)
                : null;
        SseEmitter replay = beginIdempotency(principal.userId(), requestId, idemHash);
        if (replay != null) {
            return replay;
        }
        String runId = Ulid.generate();
        String effectiveTrace = StringUtils.hasText(traceId) ? traceId : Ulid.generate();
        if (remoteExecution()) {
            // 运行与节点记录由 Python 写入，这里不预建 workflow_run，避免 runId 唯一键冲突（70010）
            audit(principal.userId(), workflowId, runId, inputs, false);
            log.info("工作流运行（智能面）owner={} workflowId={} runId={}", principal.userId(), workflowId, runId);
            return startRemote(new RemotePlan(runId, workflowId, workflow.getVersion(),
                    principal.userId(), inputs, null), principal, requestId, idemHash, effectiveTrace);
        }
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        WorkflowRun run = new WorkflowRun();
        run.setId(runId);
        run.setWorkflowId(workflowId);
        run.setWorkflowVersion(workflow.getVersion());
        run.setUserId(principal.userId());
        run.setTraceId(effectiveTrace);
        run.setStatus(WorkflowRun.STATUS_PENDING);
        run.setInputsJson(new LinkedHashMap<>(inputs));
        run.setDurationMs(0);
        run.setCreatedAt(now);
        try {
            runMapper.insert(run);
            audit(principal.userId(), workflowId, runId, inputs, false);
        } catch (RuntimeException ex) {
            abandonIdempotency(principal.userId(), requestId);
            throw ex;
        }
        log.info("工作流运行创建 owner={} workflowId={} runId={}", principal.userId(), workflowId, runId);
        return start(new ExecutionPlan(run, workflow, dag, inputs, -1, Map.of(), 1),
                principal, requestId, idemHash, run.getTraceId());
    }

    /**
     * 对话内执行入口：仅允许已发布工作流，草稿态直接拒绝。
     *
     * <p>试运行（{@link #run}）仍允许草稿，便于编辑时调试；对话内属于对外可用能力，
     * 必须与实际发布版本一致。</p>
     */
    public SseEmitter runPublished(AuthPrincipal principal,
                                   String workflowId,
                                   RunWorkflowRequest request,
                                   String requestId,
                                   String traceId) {
        Workflow workflow = workflowService.requireOwned(principal, workflowId);
        if (!Workflow.STATUS_PUBLISHED.equals(workflow.getStatus())) {
            throw new BusinessException(ErrorCode.WORKFLOW_NOT_PUBLISHED);
        }
        return run(principal, workflowId, request, requestId, traceId);
    }

    public SseEmitter rerun(AuthPrincipal principal,
                            String runId,
                            RerunWorkflowRequest request,
                            String requestId,
                            String traceId) {
        WorkflowRun run = workflowService.requireOwnedRun(principal, runId);
        String fromNodeId = request == null ? null : request.fromNodeId();
        if (!StringUtils.hasText(fromNodeId)) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "fromNodeId 不能为空");
        }
        if (!WorkflowRun.STATUS_FAILED.equals(run.getStatus())
                && !WorkflowRun.STATUS_CANCELLED.equals(run.getStatus())) {
            throw new BusinessException(ErrorCode.WORKFLOW_RUNNING, "仅失败或已取消的运行可重跑");
        }
        Workflow workflow = workflowService.requireReadable(run.getWorkflowId());
        if (!workflow.getOwnerId().equals(principal.userId())) {
            throw new BusinessException(ErrorCode.WORKFLOW_NOT_FOUND);
        }
        DagDefinition dag = workflowService.parseDag(workflow.getDagJson());
        requireValidDag(dag, principal);
        List<String> order = topoOrder(dag);
        int startIndex = order.indexOf(fromNodeId);
        if (startIndex < 0) {
            throw new BusinessException(ErrorCode.WORKFLOW_NODE_NOT_FOUND);
        }

        List<WorkflowNodeRun> previous = nodeRunMapper.selectList(Wrappers.<WorkflowNodeRun>lambdaQuery()
                .eq(WorkflowNodeRun::getRunId, runId));
        int maxAttempt = previous.stream().mapToInt(row -> row.getAttempt() == null ? 0 : row.getAttempt()).max().orElse(0);
        if (maxAttempt >= RERUN_MAX_ATTEMPTS) {
            throw new BusinessException(ErrorCode.WORKFLOW_RUNNING, "重跑次数已达上限，请新建运行");
        }
        requireRerunStart(dag, previous, fromNodeId);

        boolean remote = remoteExecution();
        Map<String, Object> reuseOutputs = new LinkedHashMap<>();
        Map<String, String> reuseStatuses = new HashMap<>();
        if (!remote) {
            // 本地执行时由 Java 从节点摘要复用上游；智能面模式下由 Python 快照负责
            LocalDateTime expireBefore = LocalDateTime.now(ZoneOffset.UTC).minus(SNAPSHOT_TTL);
            for (WorkflowNodeRun row : previous) {
                int index = order.indexOf(row.getNodeKey());
                if (index < 0 || index >= startIndex) {
                    continue;
                }
                if (WorkflowNodeRun.STATUS_SUCCESS.equals(row.getStatus())) {
                    if (row.getFinishedAt() == null || row.getFinishedAt().isBefore(expireBefore)) {
                        throw new BusinessException(ErrorCode.WORKFLOW_SNAPSHOT_EXPIRED);
                    }
                    String digest = row.getOutputDigest();
                    if (!StringUtils.hasText(digest) || digest.contains(TRUNCATED_MARK)) {
                        throw new BusinessException(ErrorCode.WORKFLOW_SNAPSHOT_EXPIRED);
                    }
                    try {
                        reuseOutputs.put(row.getNodeKey(), objectMapper.readValue(digest, Object.class));
                        reuseStatuses.put(row.getNodeKey(), WorkflowNodeRun.STATUS_SUCCESS);
                    } catch (Exception ex) {
                        throw new BusinessException(ErrorCode.WORKFLOW_SNAPSHOT_EXPIRED);
                    }
                } else if (WorkflowNodeRun.STATUS_SKIPPED.equals(row.getStatus())) {
                    reuseStatuses.put(row.getNodeKey(), WorkflowNodeRun.STATUS_SKIPPED);
                }
            }
        }

        // 幂等：校验通过后再抢占记录，避免校验失败占用 24 小时窗口
        String idemHash = StringUtils.hasText(requestId)
                ? idempotencyService.hash("workflow-rerun|" + runId + "|" + fromNodeId)
                : null;
        SseEmitter replay = beginIdempotency(principal.userId(), requestId, idemHash);
        if (replay != null) {
            return replay;
        }

        Map<String, Object> inputs = run.getInputsJson() == null ? Map.of() : run.getInputsJson();
        String effectiveTrace = StringUtils.hasText(traceId) ? traceId : run.getTraceId();
        if (remote) {
            // 不预置 running，python prepare_rerun 要求原状态为 failed/cancelled
            audit(principal.userId(), run.getWorkflowId(), runId, inputs, true);
            log.info("工作流重跑（智能面）owner={} runId={} from={} attempt={}",
                    principal.userId(), runId, fromNodeId, maxAttempt + 1);
            return startRemote(new RemotePlan(runId, run.getWorkflowId(), workflow.getVersion(),
                    principal.userId(), inputs, fromNodeId), principal, requestId, idemHash, effectiveTrace);
        }

        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        try {
            runMapper.update(null, Wrappers.<WorkflowRun>update()
                    .eq("id", runId)
                    .set("status", WorkflowRun.STATUS_RUNNING)
                    .set("started_at", now)
                    .set("finished_at", null)
                    .set("duration_ms", 0)
                    .set("error_code", null)
                    .set("error_message", null));
            audit(principal.userId(), run.getWorkflowId(), runId, inputs, true);
        } catch (RuntimeException ex) {
            abandonIdempotency(principal.userId(), requestId);
            throw ex;
        }
        run.setStatus(WorkflowRun.STATUS_RUNNING);
        run.setStartedAt(now);
        run.setFinishedAt(null);
        run.setDurationMs(0);
        run.setErrorCode(null);
        run.setErrorMessage(null);

        log.info("工作流重跑 owner={} runId={} from={} attempt={}",
                principal.userId(), runId, fromNodeId, maxAttempt + 1);
        return start(new ExecutionPlan(run, workflow, dag, inputs, startIndex, reuseOutputs, maxAttempt + 1),
                principal, requestId, idemHash, effectiveTrace);
    }

    private void audit(String userId, String workflowId, String runId, Map<String, Object> inputs, boolean rerun) {
        Map<String, Object> detail = new LinkedHashMap<>();
        detail.put("runId", runId);
        detail.put("inputKeys", inputs.keySet());
        detail.put("rerun", rerun);
        auditLogService.record(userId, "workflow.run", "workflow", workflowId, detail, true);
    }

    private void ensureNoRunning(String workflowId) {
        long running = runMapper.selectCount(Wrappers.<WorkflowRun>lambdaQuery()
                .eq(WorkflowRun::getWorkflowId, workflowId)
                .in(WorkflowRun::getStatus, WorkflowRun.STATUS_PENDING, WorkflowRun.STATUS_RUNNING));
        if (running > 0) {
            throw new BusinessException(ErrorCode.WORKFLOW_RUNNING);
        }
    }

    private void requireValidDag(DagDefinition dag, AuthPrincipal principal) {
        ValidationResult result = dagValidator.validate(dag, principal.userId(), principal.role());
        if (result.valid()) {
            return;
        }
        if (result.errors().stream().anyMatch(error -> "TYPE".equals(error.rule()))) {
            throw new BusinessException(ErrorCode.WORKFLOW_NODE_TYPE_UNSUPPORTED, result.errors().get(0).message());
        }
        throw new BusinessException(ErrorCode.WORKFLOW_DAG_INVALID, "DAG 校验失败：" + result.summary());
    }

    private SseEmitter start(ExecutionPlan plan, AuthPrincipal principal, String requestId,
                             String idemHash, String traceId) {
        SseEmitter emitter = new SseEmitter(EMITTER_TIMEOUT_MS);
        String rid = StringUtils.hasText(requestId) ? requestId : Ulid.generate();
        try {
            streamExecutor.execute(() -> execute(plan, emitter, principal, rid, idemHash, traceId));
        } catch (RuntimeException ex) {
            finishRun(plan.run().getId(), WorkflowRun.STATUS_FAILED, null,
                    String.valueOf(ErrorCode.WORKFLOW_NODE_FAILED.getCode()), "执行线程不可用", 0);
            if (idemHash != null) {
                idempotencyService.abandon(principal.userId(), requestId);
            }
            throw ex;
        }
        return emitter;
    }

    private SseEmitter startRemote(RemotePlan plan, AuthPrincipal principal, String requestId,
                                   String idemHash, String traceId) {
        SseEmitter emitter = new SseEmitter(EMITTER_TIMEOUT_MS);
        String rid = StringUtils.hasText(requestId) ? requestId : Ulid.generate();
        try {
            streamExecutor.execute(() -> executeRemote(plan, emitter, principal, rid, idemHash, traceId));
        } catch (RuntimeException ex) {
            if (idemHash != null) {
                idempotencyService.abandon(principal.userId(), requestId);
            }
            throw ex;
        }
        return emitter;
    }

    /**
     * 智能面执行：运行/节点记录由 Python 落库，这里只转发事件、维持心跳并在结束后补发站内通知。
     */
    private void executeRemote(RemotePlan plan, SseEmitter emitter, AuthPrincipal principal,
                               String requestId, String idemHash, String traceId) {
        if (StringUtils.hasText(traceId)) {
            MDC.put(Result.TRACE_ID_MDC_KEY, traceId);
        }
        long startedAt = System.currentTimeMillis();
        IdempotencyService.FrameCollector collector = new IdempotencyService.FrameCollector();
        SseEventWriter writer = new SseEventWriter(emitter, objectMapper, collector::add);
        boolean completed = false;
        long heartbeatMillis = Math.max(1000, properties.agent().heartbeat().toMillis());
        ScheduledFuture<?> heartbeat = heartbeatScheduler.scheduleAtFixedRate(
                writer::ping, heartbeatMillis, heartbeatMillis, TimeUnit.MILLISECONDS);
        try {
            HttpWorkflowAgentClient.StreamOutcome outcome = plan.fromNodeId() == null
                    ? agentClient.streamRun(plan.runId(), plan.workflowId(), plan.workflowVersion(),
                    plan.userId(), plan.inputs(), traceId, eventSink(writer))
                    : agentClient.streamRerun(plan.runId(), plan.fromNodeId(), plan.userId(), traceId,
                    eventSink(writer));
            completed = true;
            if (outcome.success()) {
                notificationService.notifyWorkflowFinished(principal.userId(), plan.runId(), true, null);
            } else {
                notificationService.notifyWorkflowFinished(principal.userId(), plan.runId(), false, outcome.message());
            }
            emitter.complete();
            log.info("工作流智能面运行结束 runId={} success={} durationMs={}",
                    plan.runId(), outcome.success(), elapsed(startedAt));
        } catch (ClientGoneException ex) {
            log.info("工作流客户端断开 runId={}", plan.runId());
        } catch (BusinessException ex) {
            notificationService.notifyWorkflowFinished(principal.userId(), plan.runId(), false, ex.getMessage());
            sendQuietly(writer, "error", new SsePayloads.Error(ex.getErrorCode().getCode(), ex.getMessage(), true));
            sendQuietly(writer, "done", new SsePayloads.Done("error", elapsed(startedAt), null, 0, 0));
            completeQuietly(emitter);
            log.warn("工作流智能面运行失败 runId={} code={} message={}",
                    plan.runId(), ex.getErrorCode().getCode(), ex.getMessage());
        } catch (Exception ex) {
            notificationService.notifyWorkflowFinished(principal.userId(), plan.runId(), false, "工作流执行失败");
            sendQuietly(writer, "error", new SsePayloads.Error(
                    ErrorCode.WORKFLOW_NODE_FAILED.getCode(), "工作流执行失败", true));
            sendQuietly(writer, "done", new SsePayloads.Done("error", elapsed(startedAt), null, 0, 0));
            completeQuietly(emitter);
            log.error("工作流智能面运行异常 runId={}", plan.runId(), ex);
        } finally {
            heartbeat.cancel(false);
            if (idemHash != null) {
                if (completed) {
                    idempotencyService.completeSse(principal.userId(), requestId, idemHash, collector.frames());
                } else {
                    idempotencyService.abandon(principal.userId(), requestId);
                }
            }
            MDC.remove(Result.TRACE_ID_MDC_KEY);
        }
    }

    private HttpWorkflowAgentClient.WorkflowEventSink eventSink(SseEventWriter writer) {
        return (event, data) -> {
            try {
                writer.send(event, data);
            } catch (Exception ex) {
                throw new ClientGoneException("工作流 SSE 连接已关闭", ex);
            }
        };
    }

    private void abandonIdempotency(String userId, String requestId) {
        if (StringUtils.hasText(requestId)) {
            idempotencyService.abandon(userId, requestId);
        }
    }

    /**
     * 抢占幂等记录：首次执行继续，已完成的重放帧，同键不同体或处理中直接拒绝。
     */
    private SseEmitter beginIdempotency(String userId, String requestId, String idemHash) {
        if (!StringUtils.hasText(requestId)) {
            return null;
        }
        IdempotencyService.Begin begin = idempotencyService.begin(userId, requestId, idemHash);
        return switch (begin.outcome()) {
            case PROCEED -> null;
            case CONFLICT -> throw new BusinessException(ErrorCode.IDEMPOTENT_CONFLICT);
            case IN_PROGRESS -> throw new BusinessException(ErrorCode.IDEMPOTENT_IN_PROGRESS);
            case REPLAY -> replayStream(begin.frames());
        };
    }

    private SseEmitter replayStream(List<IdempotencyService.SseFrame> frames) {
        RequestAttributes attributes = RequestContextHolder.getRequestAttributes();
        if (attributes instanceof ServletRequestAttributes servlet) {
            servlet.getResponse().setHeader("X-Idempotent-Replay", "true");
        }
        SseEmitter emitter = new SseEmitter(EMITTER_TIMEOUT_MS);
        SseEventWriter writer = new SseEventWriter(emitter, objectMapper);
        try {
            if (frames != null) {
                for (IdempotencyService.SseFrame frame : frames) {
                    writer.sendRaw(frame.id(), frame.event(), frame.data());
                }
            }
            emitter.complete();
        } catch (Exception ex) {
            log.warn("工作流 SSE 幂等重放失败，直接结束连接", ex);
            try {
                emitter.completeWithError(ex);
            } catch (RuntimeException ignored) {
                // 连接已关闭，无需再处理
            }
        }
        return emitter;
    }

    private void execute(ExecutionPlan plan, SseEmitter emitter, AuthPrincipal principal,
                         String requestId, String idemHash, String traceId) {
        String runId = plan.run().getId();
        if (StringUtils.hasText(traceId)) {
            MDC.put(Result.TRACE_ID_MDC_KEY, traceId);
        }
        long startedAt = System.currentTimeMillis();
        IdempotencyService.FrameCollector collector = new IdempotencyService.FrameCollector();
        SseEventWriter writer = new SseEventWriter(emitter, objectMapper, collector::add);
        boolean completed = false;
        long heartbeatMillis = Math.max(1000, properties.agent().heartbeat().toMillis());
        ScheduledFuture<?> heartbeat = heartbeatScheduler.scheduleAtFixedRate(
                writer::ping, heartbeatMillis, heartbeatMillis, TimeUnit.MILLISECONDS);

        Map<String, Object> outputs = new LinkedHashMap<>(plan.reuseOutputs());
        Map<String, String> statuses = new LinkedHashMap<>(plan.reuseStatuses());
        int tokensIn = 0;
        int tokensOut = 0;

        try {
            markRunning(runId, toUtc(startedAt));
            writer.send("start", new SsePayloads.Start(requestId, null, null, runId,
                    "workflow", "workflow", properties.agent().model(), startedAt));

            Map<String, Object> vars = new LinkedHashMap<>(plan.dag().variables());
            vars.putAll(plan.inputs());
            Map<String, DagNode> nodeMap = new LinkedHashMap<>();
            plan.dag().nodes().forEach(node -> nodeMap.put(node.id(), node));
            Map<String, List<DagEdge>> incoming = incomingEdges(plan.dag());
            List<String> order = topoOrder(plan.dag());

            for (int index = 0; index < order.size(); index++) {
                String nodeKey = order.get(index);
                DagNode node = nodeMap.get(nodeKey);
                if (node == null) {
                    continue;
                }
                if (index < plan.startIndex()) {
                    continue;
                }
                if (System.currentTimeMillis() - startedAt > MAX_TOTAL_MS) {
                    throw new BusinessException(ErrorCode.WORKFLOW_TIMEOUT);
                }
                if (!isActive(nodeKey, incoming, statuses, outputs)) {
                    persistNodeRun(runId, nodeKey, plan.attempt(), WorkflowNodeRun.STATUS_SKIPPED,
                            "", "", "", 0, 0, 0, null, null, null);
                    statuses.put(nodeKey, WorkflowNodeRun.STATUS_SKIPPED);
                    writer.send("workflow_node", new NodeEvent(runId, nodeKey, node.name(),
                            WorkflowNodeRun.STATUS_SKIPPED, plan.attempt(), 0));
                    continue;
                }

                long nodeStart = System.currentTimeMillis();
                String renderedInput = renderInput(node, vars, outputs);
                String inputDigest = digest(renderedInput);
                String nodeRunId = persistNodeRun(runId, nodeKey, plan.attempt(), WorkflowNodeRun.STATUS_RUNNING,
                        inputDigest, "", payload(renderedInput), 0, 0, 0, null, null, toUtc(nodeStart));
                writer.send("workflow_node", new NodeEvent(runId, nodeKey, node.name(),
                        WorkflowNodeRun.STATUS_RUNNING, plan.attempt(), 0));

                try {
                    NodeResult result = executeNode(node, new RenderContext(vars, outputs),
                            writer, runId, plan.attempt(), principal);
                    tokensIn += result.tokensIn();
                    tokensOut += result.tokensOut();
                    long duration = System.currentTimeMillis() - nodeStart;
                    outputs.put(nodeKey, result.output());
                    statuses.put(nodeKey, WorkflowNodeRun.STATUS_SUCCESS);
                    updateNodeRun(nodeRunId, WorkflowNodeRun.STATUS_SUCCESS, digest(result.output()),
                            payload(result.output()), result.tokensIn(), result.tokensOut(),
                            (int) duration, null, null, toUtc(nodeStart + duration));
                    writer.send("workflow_node", new NodeEvent(runId, nodeKey, node.name(),
                            WorkflowNodeRun.STATUS_SUCCESS, plan.attempt(), duration));
                } catch (BusinessException ex) {
                    long duration = System.currentTimeMillis() - nodeStart;
                    int code = ex.getErrorCode().getCode();
                    updateNodeRun(nodeRunId, WorkflowNodeRun.STATUS_FAILED, "", "",
                            0, 0, (int) duration, String.valueOf(code), ex.getMessage(), toUtc(nodeStart + duration));
                    writer.send("workflow_node", new NodeEvent(runId, nodeKey, node.name(),
                            WorkflowNodeRun.STATUS_FAILED, plan.attempt(), duration));
                    markRemainingSkipped(order, index + 1, runId, plan.attempt(), nodeMap, writer);
                    throw ex;
                } catch (Exception ex) {
                    long duration = System.currentTimeMillis() - nodeStart;
                    updateNodeRun(nodeRunId, WorkflowNodeRun.STATUS_FAILED, "", "",
                            0, 0, (int) duration, String.valueOf(ErrorCode.WORKFLOW_NODE_FAILED.getCode()),
                            truncateMessage(ex.getMessage()), toUtc(nodeStart + duration));
                    writer.send("workflow_node", new NodeEvent(runId, nodeKey, node.name(),
                            WorkflowNodeRun.STATUS_FAILED, plan.attempt(), duration));
                    markRemainingSkipped(order, index + 1, runId, plan.attempt(), nodeMap, writer);
                    throw new BusinessException(ErrorCode.WORKFLOW_NODE_FAILED,
                            "节点「" + node.name() + "」执行失败：" + truncateMessage(ex.getMessage()));
                }
            }

            int latency = elapsed(startedAt);
            finishRun(runId, WorkflowRun.STATUS_SUCCESS, outputs, null, null, latency);
            notificationService.notifyWorkflowFinished(principal.userId(), runId, true, null);
            writer.send("usage", new SsePayloads.Usage(tokensIn, tokensOut, 0));
            writer.send("done", new SsePayloads.Done("stop", latency, null, tokensIn, tokensOut));
            completed = true;
            emitter.complete();
            log.info("工作流运行完成 runId={} nodes={} tokens={}/{} durationMs={}",
                    runId, outputs.size(), tokensIn, tokensOut, latency);
        } catch (BusinessException ex) {
            int latency = elapsed(startedAt);
            int code = ex.getErrorCode().getCode();
            finishRun(runId, WorkflowRun.STATUS_FAILED, null, String.valueOf(code),
                    truncateMessage(ex.getMessage()), latency);
            notificationService.notifyWorkflowFinished(principal.userId(), runId, false, ex.getMessage());
            sendQuietly(writer, "error", new SsePayloads.Error(code, ex.getMessage(), true));
            sendQuietly(writer, "done", new SsePayloads.Done("error", latency, null, tokensIn, tokensOut));
            completeQuietly(emitter);
            log.warn("工作流运行失败 runId={} code={} message={}", runId, code, ex.getMessage());
        } catch (Exception ex) {
            int latency = elapsed(startedAt);
            finishRun(runId, WorkflowRun.STATUS_FAILED, null,
                    String.valueOf(ErrorCode.WORKFLOW_NODE_FAILED.getCode()),
                    truncateMessage(ex.getMessage()), latency);
            notificationService.notifyWorkflowFinished(principal.userId(), runId, false, "工作流执行失败");
            sendQuietly(writer, "error", new SsePayloads.Error(
                    ErrorCode.WORKFLOW_NODE_FAILED.getCode(), "工作流执行失败", true));
            sendQuietly(writer, "done", new SsePayloads.Done("error", latency, null, tokensIn, tokensOut));
            completeQuietly(emitter);
            log.error("工作流运行异常 runId={}", runId, ex);
        } finally {
            heartbeat.cancel(false);
            // 只有完整结束的流才允许重放；中断/失败清理记录，允许客户端重试
            if (idemHash != null) {
                if (completed) {
                    idempotencyService.completeSse(principal.userId(), requestId, idemHash, collector.frames());
                } else {
                    idempotencyService.abandon(principal.userId(), requestId);
                }
            }
            MDC.remove(Result.TRACE_ID_MDC_KEY);
        }
    }

    private void markRemainingSkipped(List<String> order,
                                      int fromIndex,
                                      String runId,
                                      int attempt,
                                      Map<String, DagNode> nodeMap,
                                      SseEventWriter writer) {
        for (int index = fromIndex; index < order.size(); index++) {
            String nodeKey = order.get(index);
            DagNode node = nodeMap.get(nodeKey);
            if (node == null) {
                continue;
            }
            persistNodeRun(runId, nodeKey, attempt, WorkflowNodeRun.STATUS_SKIPPED,
                    "", "", "", 0, 0, 0, null, null, null);
            sendQuietly(writer, "workflow_node", new NodeEvent(runId, nodeKey, node.name(),
                    WorkflowNodeRun.STATUS_SKIPPED, attempt, 0));
        }
    }

    private NodeResult executeNode(DagNode node,
                                   RenderContext ctx,
                                   SseEventWriter writer,
                                   String runId,
                                   int attempt,
                                   AuthPrincipal principal) throws InterruptedException {
        return switch (node.type() == null ? "" : node.type()) {
            case DagNode.TYPE_LLM -> executeLlm(node, ctx, writer, runId, attempt);
            case DagNode.TYPE_TOOL -> executeTool(node, ctx, principal);
            case DagNode.TYPE_RETRIEVER -> executeRetriever(node, ctx, principal);
            case DagNode.TYPE_CONDITION -> executeCondition(node, ctx);
            default -> throw new BusinessException(ErrorCode.WORKFLOW_NODE_TYPE_UNSUPPORTED);
        };
    }

    /**
     * LLM 节点：模板优先级为节点 prompt、promptId 对应启用模板、内置默认模板。
     */
    private NodeResult executeLlm(DagNode node, RenderContext ctx, SseEventWriter writer, String runId, int attempt)
            throws InterruptedException {
        String template = text(node.config().get("prompt"));
        if (!StringUtils.hasText(template)) {
            template = promptService.resolveContent(text(node.config().get("promptId")));
        }
        if (!StringUtils.hasText(template)) {
            template = DEFAULT_LLM_PROMPT;
        }
        String prompt = render(template, ctx);
        String seed = prompt.length() > 200 ? prompt.substring(0, 200) + "…" : prompt;
        String answer = "（本地模拟 LLM｜" + node.name() + "）" + seed
                + "\n\n已结合 " + ctx.outputs().size() + " 个上游节点结果完成生成。";
        for (int offset = 0; offset < answer.length(); offset += 10) {
            Thread.sleep(20);
            writer.sendUnchecked("token", new SsePayloads.Token(
                    answer.substring(offset, Math.min(answer.length(), offset + 10))));
        }
        int in = TokenEstimator.estimate(prompt);
        int out = TokenEstimator.estimate(answer);
        Map<String, Object> output = new LinkedHashMap<>();
        output.put("text", answer);
        output.put("usage", Map.of("inputTokens", in, "outputTokens", out));
        return new NodeResult(output, in, out);
    }

    private NodeResult executeTool(DagNode node, RenderContext ctx, AuthPrincipal principal) throws InterruptedException {
        String server = text(node.config().get("server"));
        String tool = text(node.config().get("tool"));
        if (!toolAccessService.isAuthorized(principal.userId(), principal.role(), server, tool)) {
            throw new BusinessException(ErrorCode.TOOL_UNAUTHORIZED, "工具未授权：" + server + "." + tool);
        }
        Map<String, Object> args = new LinkedHashMap<>();
        if (node.config().get("args") instanceof Map<?, ?> map) {
            map.forEach((key, value) -> args.put(String.valueOf(key),
                    value instanceof String str ? render(str, ctx) : value));
        }
        Thread.sleep(30);
        Map<String, Object> output = new LinkedHashMap<>();
        output.put("server", server);
        output.put("tool", tool);
        output.put("args", args);
        output.put("status", "success");
        output.put("result", "本地模拟工具结果（未接入真实 MCP 服务）");
        return new NodeResult(output, 0, 0);
    }

    /**
     * 检索节点：按知识库范围做关键词召回；检索异常返回空结果，不使流程失败（04 §11.2）。
     */
    private NodeResult executeRetriever(DagNode node, RenderContext ctx, AuthPrincipal principal) {
        List<String> kbIds = textList(node.config().get("kbIds"));
        if (kbIds.isEmpty()) {
            return new NodeResult(emptyRetrieval(), 0, 0);
        }
        kbIds.forEach(kbId -> knowledgeBaseService.requireVisible(principal.userId(), kbId));
        String query = text(node.config().get("query"));
        query = StringUtils.hasText(query) ? render(query, ctx) : text(ctx.vars().get("input"));
        int topK = node.config().get("topK") instanceof Number number ? number.intValue() : 5;
        topK = Math.min(20, Math.max(1, topK));

        List<Map<String, Object>> items;
        try {
            items = search(query, kbIds, topK);
        } catch (RuntimeException ex) {
            log.warn("检索节点降级为空结果 node={} query={}", node.id(), query, ex);
            items = List.of();
        }
        Map<String, Object> output = new LinkedHashMap<>();
        output.put("items", items);
        output.put("count", items.size());
        output.put("citations", items);
        return new NodeResult(output, 0, 0);
    }

    private NodeResult executeCondition(DagNode node, RenderContext ctx) {
        String left = render(text(node.config().get("left")), ctx);
        String op = text(node.config().get("op"));
        Object right = node.config().get("right");
        boolean value = compare(left, op, right);
        return new NodeResult(value, 0, 0);
    }

    private boolean compare(String left, String op, Object right) {
        String rightText = right == null ? "" : String.valueOf(right);
        return switch (op) {
            case "empty" -> !StringUtils.hasText(left);
            case "contains" -> left.contains(rightText);
            case "regex" -> {
                try {
                    yield Pattern.compile(rightText).matcher(left).find();
                } catch (Exception ex) {
                    throw new BusinessException(ErrorCode.WORKFLOW_NODE_FAILED, "条件正则非法：" + rightText);
                }
            }
            case "gt", "gte", "lt", "lte" -> {
                double leftValue = parseNumber(left, "left");
                double rightValue = parseNumber(rightText, "right");
                yield switch (op) {
                    case "gt" -> leftValue > rightValue;
                    case "gte" -> leftValue >= rightValue;
                    case "lt" -> leftValue < rightValue;
                    default -> leftValue <= rightValue;
                };
            }
            case "ne" -> !equalsValue(left, right);
            default -> equalsValue(left, right);
        };
    }

    private boolean equalsValue(String left, Object right) {
        if (right instanceof Number) {
            try {
                return Double.parseDouble(left.trim()) == ((Number) right).doubleValue();
            } catch (NumberFormatException ex) {
                return false;
            }
        }
        return left.equals(right == null ? "" : String.valueOf(right));
    }

    private double parseNumber(String value, String field) {
        try {
            return Double.parseDouble(value == null ? "" : value.trim());
        } catch (NumberFormatException ex) {
            throw new BusinessException(ErrorCode.WORKFLOW_NODE_FAILED, "条件比较的 " + field + " 不是数字");
        }
    }

    private boolean isActive(String nodeKey,
                             Map<String, List<DagEdge>> incoming,
                             Map<String, String> statuses,
                             Map<String, Object> outputs) {
        List<DagEdge> edges = incoming.getOrDefault(nodeKey, List.of());
        if (edges.isEmpty()) {
            return true;
        }
        for (DagEdge edge : edges) {
            String sourceStatus = statuses.get(edge.source());
            if (!WorkflowNodeRun.STATUS_SUCCESS.equals(sourceStatus)) {
                continue;
            }
            if (!StringUtils.hasText(edge.when())) {
                return true;
            }
            Object output = outputs.get(edge.source());
            String when = edge.when().trim().toLowerCase(Locale.ROOT);
            if (output instanceof Boolean bool) {
                if (when.equals(String.valueOf(bool))) {
                    return true;
                }
            } else if (when.equalsIgnoreCase(String.valueOf(output))) {
                return true;
            }
        }
        return false;
    }

    private Map<String, List<DagEdge>> incomingEdges(DagDefinition dag) {
        Map<String, List<DagEdge>> incoming = new LinkedHashMap<>();
        for (DagEdge edge : dag.edges()) {
            incoming.computeIfAbsent(edge.target(), key -> new ArrayList<>()).add(edge);
        }
        return incoming;
    }

    /**
     * Kahn 拓扑排序，保持节点声明顺序稳定。
     */
    List<String> topoOrder(DagDefinition dag) {
        Map<String, Integer> degree = new LinkedHashMap<>();
        Map<String, List<String>> outgoing = new HashMap<>();
        for (DagNode node : dag.nodes()) {
            degree.putIfAbsent(node.id(), 0);
        }
        for (DagEdge edge : dag.edges()) {
            if (degree.containsKey(edge.source()) && degree.containsKey(edge.target())) {
                degree.merge(edge.target(), 1, Integer::sum);
                outgoing.computeIfAbsent(edge.source(), key -> new ArrayList<>()).add(edge.target());
            }
        }
        Deque<String> queue = new ArrayDeque<>();
        degree.forEach((id, value) -> {
            if (value == 0) {
                queue.add(id);
            }
        });
        List<String> order = new ArrayList<>();
        while (!queue.isEmpty()) {
            String current = queue.poll();
            order.add(current);
            for (String next : outgoing.getOrDefault(current, List.of())) {
                if (degree.merge(next, -1, Integer::sum) == 0) {
                    queue.add(next);
                }
            }
        }
        return order;
    }

    private void requireRerunStart(DagDefinition dag, List<WorkflowNodeRun> previous, String fromNodeId) {
        Set<String> failed = new LinkedHashSet<>();
        int maxAttempt = 0;
        Set<String> latestFailed = new HashSet<>();
        for (WorkflowNodeRun row : previous) {
            int attempt = row.getAttempt() == null ? 0 : row.getAttempt();
            if (attempt > maxAttempt) {
                maxAttempt = attempt;
                latestFailed.clear();
            }
            if (attempt == maxAttempt && WorkflowNodeRun.STATUS_FAILED.equals(row.getStatus())) {
                latestFailed.add(row.getNodeKey());
            }
        }
        failed.addAll(latestFailed);
        if (failed.isEmpty()) {
            return;
        }
        if (failed.contains(fromNodeId)) {
            return;
        }
        Map<String, List<String>> outgoing = new HashMap<>();
        for (DagEdge edge : dag.edges()) {
            outgoing.computeIfAbsent(edge.source(), key -> new ArrayList<>()).add(edge.target());
        }
        Deque<String> queue = new ArrayDeque<>(failed);
        Set<String> visited = new HashSet<>();
        while (!queue.isEmpty()) {
            String current = queue.poll();
            for (String next : outgoing.getOrDefault(current, List.of())) {
                if (visited.add(next)) {
                    if (next.equals(fromNodeId)) {
                        return;
                    }
                    queue.add(next);
                }
            }
        }
        throw new BusinessException(ErrorCode.WORKFLOW_NODE_NOT_FOUND);
    }

    private List<Map<String, Object>> search(String query, List<String> kbIds, int topK) {
        List<ChunkMeta> candidates = chunkMetaMapper.selectList(Wrappers.<ChunkMeta>lambdaQuery()
                .in(ChunkMeta::getKbId, kbIds)
                .eq(ChunkMeta::getLevel, ChunkMeta.LEVEL_CHILD)
                .eq(ChunkMeta::getEnabled, 1)
                .orderByAsc(ChunkMeta::getSeq)
                .last("LIMIT " + MAX_CHUNKS));
        List<String> terms = terms(query);
        List<Map.Entry<ChunkMeta, Double>> scored = new ArrayList<>();
        for (ChunkMeta chunk : candidates) {
            double score = coverage(terms, chunk.getContent() == null ? "" : chunk.getContent());
            if (score > 0) {
                scored.add(Map.entry(chunk, score));
            }
        }
        scored.sort(Map.Entry.<ChunkMeta, Double>comparingByValue(Comparator.reverseOrder()));
        List<ChunkMeta> hits = scored.stream().limit(topK).map(Map.Entry::getKey).toList();
        Map<String, String> titles = documentNames(hits);
        List<Map<String, Object>> items = new ArrayList<>(hits.size());
        for (int index = 0; index < hits.size(); index++) {
            ChunkMeta chunk = hits.get(index);
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("index", index + 1);
            item.put("chunkId", chunk.getChunkId());
            item.put("docId", chunk.getDocId());
            item.put("title", titles.getOrDefault(chunk.getDocId(), ""));
            item.put("page", chunk.getPageStart());
            item.put("score", round(scored.get(index).getValue()));
            item.put("snippet", snippet(chunk.getContent()));
            items.add(item);
        }
        return items;
    }

    /** 中文 2-gram、西文按空格分词，去重后上限 32 项 */
    private List<String> terms(String query) {
        String cleaned = (query == null ? "" : query).toLowerCase(Locale.ROOT)
                .replaceAll("[\\p{Punct}\\s]+", " ").trim();
        Set<String> terms = new LinkedHashSet<>();
        for (String part : cleaned.split(" ")) {
            if (part.isEmpty()) {
                continue;
            }
            boolean han = part.codePoints().allMatch(cp -> Character.UnicodeScript.of(cp) == Character.UnicodeScript.HAN);
            if (han) {
                if (part.length() <= 2) {
                    terms.add(part);
                } else {
                    for (int i = 0; i + 2 <= part.length(); i++) {
                        terms.add(part.substring(i, i + 2));
                    }
                }
            } else if (part.length() >= 2) {
                terms.add(part);
            }
            if (terms.size() >= 32) {
                break;
            }
        }
        return new ArrayList<>(terms);
    }

    private double coverage(List<String> terms, String content) {
        if (terms.isEmpty()) {
            return 0;
        }
        String normalized = content.toLowerCase(Locale.ROOT);
        double hits = 0;
        for (String term : terms) {
            int index = 0;
            int count = 0;
            while ((index = normalized.indexOf(term, index)) >= 0 && count < 5) {
                count++;
                index += term.length();
            }
            hits += count * term.length();
        }
        return hits / (hits + 30.0);
    }

    private Map<String, String> documentNames(List<ChunkMeta> chunks) {
        List<String> docIds = chunks.stream().map(ChunkMeta::getDocId).filter(StringUtils::hasText)
                .distinct().toList();
        if (docIds.isEmpty()) {
            return Map.of();
        }
        Map<String, String> names = new LinkedHashMap<>();
        for (Document document : documentMapper.selectBatchIds(docIds)) {
            names.put(document.getId(), document.getName());
        }
        return names;
    }

    private Map<String, Object> emptyRetrieval() {
        Map<String, Object> output = new LinkedHashMap<>();
        output.put("items", List.of());
        output.put("count", 0);
        output.put("citations", List.of());
        return output;
    }

    private String renderInput(DagNode node, Map<String, Object> vars, Map<String, Object> outputs) {
        Map<String, Object> input = new LinkedHashMap<>();
        input.put("nodeId", node.id());
        input.put("type", node.type());
        input.put("config", node.config());
        input.put("variables", vars);
        input.put("upstream", outputs);
        return writeJson(input);
    }

    private String render(String template, RenderContext ctx) {
        if (!StringUtils.hasText(template)) {
            return "";
        }
        Matcher matcher = VARIABLE.matcher(template);
        StringBuilder builder = new StringBuilder();
        while (matcher.find()) {
            String expression = matcher.group(1).trim();
            matcher.appendReplacement(builder, Matcher.quoteReplacement(stringify(resolve(expression, ctx))));
        }
        matcher.appendTail(builder);
        return builder.toString();
    }

    private Object resolve(String expression, RenderContext ctx) {
        if (!StringUtils.hasText(expression)) {
            return "";
        }
        if (expression.startsWith("vars.")) {
            return ctx.vars().get(expression.substring(5));
        }
        if (expression.startsWith("inputs.")) {
            return ctx.vars().get(expression.substring(7));
        }
        String bare = expression.startsWith("vars.") ? expression.substring(5) : expression;
        if (ctx.vars().containsKey(bare)) {
            return ctx.vars().get(bare);
        }
        int dot = expression.indexOf('.');
        if (dot > 0) {
            String nodeId = expression.substring(0, dot);
            String key = expression.substring(dot + 1);
            Object output = ctx.outputs().get(nodeId);
            if (output instanceof Map<?, ?> map) {
                return map.get(key);
            }
            return "output".equals(key) || "text".equals(key) ? output : null;
        }
        if ("context".equals(expression)) {
            return writeJson(ctx.outputs());
        }
        if ("nodeName".equals(expression)) {
            return "";
        }
        return ctx.outputs().get(expression);
    }

    private String stringify(Object value) {
        if (value == null) {
            return "";
        }
        if (value instanceof String text) {
            return text;
        }
        if (value instanceof Number || value instanceof Boolean) {
            return String.valueOf(value);
        }
        return writeJson(value);
    }

    private String writeJson(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (Exception ex) {
            return String.valueOf(value);
        }
    }

    private String digest(Object value) {
        String json = value instanceof String text ? text : writeJson(value);
        if (json == null) {
            return "";
        }
        if (json.length() <= DIGEST_MAX) {
            return json;
        }
        int truncated = json.length() - DIGEST_MAX;
        return json.substring(0, DIGEST_HALF) + TRUNCATED_MARK + truncated + "字符]…"
                + json.substring(json.length() - DIGEST_HALF);
    }

    /**
     * 节点入参/出参快照，保留完整 JSON 便于运行详情排查，超出上限时仅截断尾部。
     */
    private String payload(Object value) {
        String json = value instanceof String text ? text : writeJson(value);
        if (json == null) {
            return "";
        }
        if (json.length() <= PAYLOAD_MAX) {
            return json;
        }
        return json.substring(0, PAYLOAD_MAX) + TRUNCATED_MARK + (json.length() - PAYLOAD_MAX) + "字符]";
    }

    private String persistNodeRun(String runId,
                                  String nodeKey,
                                  int attempt,
                                  String status,
                                  String inputDigest,
                                  String outputDigest,
                                  String inputJson,
                                  int tokensIn,
                                  int tokensOut,
                                  int durationMs,
                                  String errorCode,
                                  String errorMessage,
                                  LocalDateTime startedAt) {
        WorkflowNodeRun row = new WorkflowNodeRun();
        row.setId(Ulid.generate());
        row.setRunId(runId);
        row.setNodeKey(nodeKey);
        row.setAttempt(attempt);
        row.setStatus(status);
        row.setInputDigest(inputDigest == null ? "" : inputDigest);
        row.setOutputDigest(outputDigest == null ? "" : outputDigest);
        row.setInputJson(inputJson == null ? "" : inputJson);
        row.setTokensIn(tokensIn);
        row.setTokensOut(tokensOut);
        row.setDurationMs(durationMs);
        row.setErrorCode(errorCode);
        row.setErrorMessage(errorMessage);
        row.setStartedAt(startedAt);
        row.setFinishedAt(WorkflowNodeRun.STATUS_RUNNING.equals(status) ? null : LocalDateTime.now(ZoneOffset.UTC));
        nodeRunMapper.insert(row);
        return row.getId();
    }

    private void updateNodeRun(String id,
                               String status,
                               String outputDigest,
                               String outputJson,
                               int tokensIn,
                               int tokensOut,
                               int durationMs,
                               String errorCode,
                               String errorMessage,
                               LocalDateTime finishedAt) {
        nodeRunMapper.update(null, Wrappers.<WorkflowNodeRun>update()
                .eq("id", id)
                .set("status", status)
                .set("output_digest", outputDigest == null ? "" : outputDigest)
                .set("output_json", outputJson == null ? "" : outputJson)
                .set("tokens_in", tokensIn)
                .set("tokens_out", tokensOut)
                .set("duration_ms", durationMs)
                .set("error_code", errorCode)
                .set("error_message", errorMessage)
                .set("finished_at", finishedAt));
    }

    private void markRunning(String runId, LocalDateTime startedAt) {
        runMapper.update(null, Wrappers.<WorkflowRun>update()
                .eq("id", runId)
                .set("status", WorkflowRun.STATUS_RUNNING)
                .set("started_at", startedAt));
    }

    private void finishRun(String runId,
                           String status,
                           Map<String, Object> outputs,
                           String errorCode,
                           String errorMessage,
                           int durationMs) {
        var wrapper = Wrappers.<WorkflowRun>update()
                .eq("id", runId)
                .set("status", status)
                .set("duration_ms", durationMs)
                .set("finished_at", LocalDateTime.now(ZoneOffset.UTC))
                .set("error_code", errorCode)
                .set("error_message", truncateMessage(errorMessage));
        if (outputs != null) {
            wrapper.set("outputs_json", writeJson(outputs));
        }
        runMapper.update(null, wrapper);
    }

    private void sendQuietly(SseEventWriter writer, String event, Object payload) {
        try {
            writer.send(event, payload);
        } catch (Exception ex) {
            log.debug("SSE 事件写入失败 event={}", event);
        }
    }

    private void completeQuietly(SseEmitter emitter) {
        try {
            emitter.complete();
        } catch (RuntimeException ex) {
            log.debug("SSE 关闭时连接已释放");
        }
    }

    private static int elapsed(long startedAt) {
        return (int) (System.currentTimeMillis() - startedAt);
    }

    private static LocalDateTime toUtc(long millis) {
        return LocalDateTime.ofInstant(java.time.Instant.ofEpochMilli(millis), ZoneOffset.UTC);
    }

    private static String text(Object value) {
        return value == null ? "" : String.valueOf(value);
    }

    private static List<String> textList(Object value) {
        if (!(value instanceof List<?> list)) {
            return List.of();
        }
        List<String> items = new ArrayList<>();
        for (Object item : list) {
            if (item != null && StringUtils.hasText(String.valueOf(item))) {
                items.add(String.valueOf(item).trim());
            }
        }
        return items;
    }

    private static double round(double value) {
        return Math.round(value * 10000.0) / 10000.0;
    }

    private static String snippet(String content) {
        if (!StringUtils.hasText(content)) {
            return "";
        }
        String flat = content.replaceAll("\\s+", " ").trim();
        return flat.length() <= SNIPPET_LENGTH ? flat : flat.substring(0, SNIPPET_LENGTH) + "…";
    }

    private static String truncateMessage(String message) {
        if (message == null) {
            return null;
        }
        String trimmed = message.trim();
        return trimmed.length() <= 500 ? trimmed : trimmed.substring(0, 500);
    }

    private record NodeResult(Object output, int tokensIn, int tokensOut) {
    }

    private record RenderContext(Map<String, Object> vars, Map<String, Object> outputs) {
    }

    private record ExecutionPlan(WorkflowRun run,
                                 Workflow workflow,
                                 DagDefinition dag,
                                 Map<String, Object> inputs,
                                 int startIndex,
                                 Map<String, Object> reuseOutputs,
                                 int attempt) {

        private Map<String, String> reuseStatuses() {
            Map<String, String> statuses = new LinkedHashMap<>();
            reuseOutputs.keySet().forEach(key -> statuses.put(key, WorkflowNodeRun.STATUS_SUCCESS));
            return statuses;
        }
    }

    /**
     * 智能面执行参数；{@code fromNodeId} 为空表示新建运行，否则为重跑起点。
     */
    private record RemotePlan(String runId,
                              String workflowId,
                              int workflowVersion,
                              String userId,
                              Map<String, Object> inputs,
                              String fromNodeId) {
    }

    public record NodeEvent(String runId, String nodeId, String name, String status, int attempt, long durationMs) {
    }
}
