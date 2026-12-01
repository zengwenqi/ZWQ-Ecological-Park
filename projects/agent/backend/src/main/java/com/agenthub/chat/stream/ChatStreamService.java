package com.agenthub.chat.stream;

import com.agenthub.attachment.service.AttachmentService;
import com.agenthub.auth.security.AuthPrincipal;
import com.agenthub.agent.health.PythonHealthMonitor;
import com.agenthub.chat.agent.AgentCitation;
import com.agenthub.chat.agent.AgentEventSink;
import com.agenthub.chat.agent.AgentHistoryMessage;
import com.agenthub.chat.agent.AgentMemory;
import com.agenthub.chat.agent.AgentRouteClient;
import com.agenthub.chat.agent.AgentRouteDecision;
import com.agenthub.chat.agent.AgentRouteQuery;
import com.agenthub.chat.agent.AgentStreamClient;
import com.agenthub.chat.agent.AgentStreamRequest;
import com.agenthub.chat.agent.AgentToolCall;
import com.agenthub.chat.agent.AgentToolResult;
import com.agenthub.chat.agent.AgentUsage;
import com.agenthub.chat.context.ContextWindowService;
import com.agenthub.chat.routing.ModelRouter;
import com.agenthub.common.api.Result;
import com.agenthub.common.error.BusinessException;
import com.agenthub.common.error.ErrorCode;
import com.agenthub.common.idempotency.IdempotencyService;
import com.agenthub.common.util.TokenEstimator;
import com.agenthub.common.util.Ulid;
import com.agenthub.config.AppProperties;
import com.agenthub.conversation.dto.RegenerateRequest;
import com.agenthub.conversation.dto.SendMessageRequest;
import com.agenthub.conversation.entity.Conversation;
import com.agenthub.conversation.entity.Message;
import com.agenthub.conversation.service.ConversationService;
import com.agenthub.conversation.service.MessageService;
import com.agenthub.conversation.vo.StopVO;
import com.agenthub.memory.service.MemoryService;
import com.agenthub.memory.vo.MemoryVO;
import com.agenthub.model.service.ModelConfigService;
import com.agenthub.tool.entity.ToolCallLog;
import com.agenthub.tool.service.McpServerService;
import com.agenthub.tool.service.ToolCallLogService;
import com.agenthub.user.entity.User;
import com.agenthub.user.service.UserService;
import com.agenthub.workspace.service.WorkspaceArtifactService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import org.springframework.web.context.request.RequestAttributes;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Pattern;

/**
 * SSE 对话网关，事件契约见 05 §11、接口见 §12.2。
 *
 * <p>关键流程：同步完成鉴权、参数校验、配额与并发校验并占位两条消息，
 * 随后把生成放到独立线程，按 {@code start → route → token* → usage → done} 顺序输出；
 * 客户端断开时中止上游并落库为 {@code interrupted}，不继续计费。</p>
 */
@Service
public class ChatStreamService {

    private static final Logger log = LoggerFactory.getLogger(ChatStreamService.class);

    private static final int CONTENT_MAX = 4000;
    private static final int KB_MAX = 3;
    /** 单轮记忆注入上限与单条长度上限，契约 §11.9 */
    private static final int INJECT_LIMIT = 5;
    private static final int INJECT_VALUE_MAX = 120;
    /** 工具超时兜底阈值，配置缺省时按契约 05 §15.3 的 10 秒 */
    private static final long DEFAULT_TOOL_TIMEOUT_MS = 10_000L;
    private static final String TIMEOUT_NOTE_PREFIX = "\n\n> 工具超时提示：";
    private static final Pattern REQUEST_ID_PATTERN = Pattern.compile("[A-Za-z0-9_-]{8,64}");

    private static final String ROUTE_FAST = "fast";
    private static final String ROUTE_DEEP = "deep";

    private final ConversationService conversationService;
    private final MessageService messageService;
    private final AttachmentService attachmentService;
    private final AgentStreamClient agentStreamClient;
    private final AgentRouteClient agentRouteClient;
    private final StreamGuard streamGuard;
    private final StreamRegistry streamRegistry;
    private final UsageQuotaService quotaService;
    private final UserService userService;
    private final MemoryService memoryService;
    private final IdempotencyService idempotencyService;
    private final ContextWindowService contextWindowService;
    private final ToolCallLogService toolCallLogService;
    private final McpServerService mcpServerService;
    private final PythonHealthMonitor healthMonitor;
    private final ModelRouter modelRouter;
    private final ModelConfigService modelConfigService;
    private final AppProperties properties;
    private final ExecutorService streamExecutor;
    private final ScheduledExecutorService heartbeatScheduler;
    private final com.fasterxml.jackson.databind.ObjectMapper objectMapper;
    private final WorkspaceArtifactService workspaceArtifactService;

    public ChatStreamService(ConversationService conversationService,
                             MessageService messageService,
                             AttachmentService attachmentService,
                             AgentStreamClient agentStreamClient,
                             ObjectProvider<AgentRouteClient> agentRouteClientProvider,
                             StreamGuard streamGuard,
                             StreamRegistry streamRegistry,
                             UsageQuotaService quotaService,
                             UserService userService,
                             MemoryService memoryService,
                             IdempotencyService idempotencyService,
                             ContextWindowService contextWindowService,
                             ToolCallLogService toolCallLogService,
                             McpServerService mcpServerService,
                             PythonHealthMonitor healthMonitor,
                             ModelRouter modelRouter,
                             ModelConfigService modelConfigService,
                             AppProperties properties,
                             WorkspaceArtifactService workspaceArtifactService,
                             @Qualifier("chatStreamExecutor") ExecutorService streamExecutor,
                             @Qualifier("chatHeartbeatScheduler") ScheduledExecutorService heartbeatScheduler,
                             com.fasterxml.jackson.databind.ObjectMapper objectMapper) {
        this.conversationService = conversationService;
        this.messageService = messageService;
        this.attachmentService = attachmentService;
        this.agentStreamClient = agentStreamClient;
        this.agentRouteClient = agentRouteClientProvider.getIfAvailable();
        this.streamGuard = streamGuard;
        this.streamRegistry = streamRegistry;
        this.quotaService = quotaService;
        this.userService = userService;
        this.memoryService = memoryService;
        this.idempotencyService = idempotencyService;
        this.contextWindowService = contextWindowService;
        this.toolCallLogService = toolCallLogService;
        this.mcpServerService = mcpServerService;
        this.healthMonitor = healthMonitor;
        this.modelRouter = modelRouter;
        this.modelConfigService = modelConfigService;
        this.properties = properties;
        this.streamExecutor = streamExecutor;
        this.heartbeatScheduler = heartbeatScheduler;
        this.objectMapper = objectMapper;
        this.workspaceArtifactService = workspaceArtifactService;
    }

    public SseEmitter stream(AuthPrincipal principal,
                             String conversationId,
                             SendMessageRequest request,
                             String requestId,
                             String traceId) {
        validateRequestId(requestId);
        String userId = principal.userId();
        Conversation conversation = conversationService.requireOwned(userId, conversationId);

        String content = request.content() == null ? "" : request.content().trim();
        if (content.isEmpty() || content.length() > CONTENT_MAX) {
            throw new BusinessException(ErrorCode.TEXT_INVALID, "消息内容需为 1-4000 个字符");
        }
        // 未显式选库时沿用会话最近一次范围，避免把 last_kb_ids 清空
        List<String> kbIds = request.kbIds() == null
                ? normalizeKbIds(conversation.getLastKbIds())
                : normalizeKbIds(request.kbIds());
        // 附件必须已就绪且属于当前用户，否则按 30018 拒绝
        List<String> attachmentDocIds = attachmentService.resolveReady(userId, request.attachments());
        if (StringUtils.hasText(request.regenerateFromMessageId())) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "发送消息不支持重新生成，请使用重新生成接口");
        }

        String mode = resolveMode(request.mode(), conversation.getDefaultMode());
        // 自定义模型：不存在、已停用或不属于当前用户按 40000 拒绝，避免把无效配置透传给智能面
        ModelConfigService.ModelRuntime customModel = resolveCustomModel(principal.userId(), request.modelId());
        RouteDecision decision = decideRoute(principal, mode, kbIds, content, attachmentDocIds.size(), traceId);
        // 绑定工作空间后需要工具循环读写文件，auto 场景强制走深度路径；显式快速模式仍尊重用户选择
        if (conversation.getWorkspaceNodeId() != null && !ROUTE_FAST.equals(mode)) {
            decision = new RouteDecision(ROUTE_DEEP, "workspace_bound", 1.0);
        }
        List<String> allowedTools = resolveAllowedTools(principal, decision);

        // 上下文预算：超阈值时把旧消息压成摘要并落库水位，再携带最近若干轮历史
        ContextWindowService.Plan contextPlan = contextWindowService.prepare(
                conversation, null, content, contextPolicy());

        // 记忆注入：开关关闭或无相关记忆时返回空列表，不发 memory 事件
        List<MemoryVO> memories = memoryService.searchForInjection(userId, content, 5);
        String idemHash = idempotencyService.hash(
                conversationId + "|" + content + "|" + kbIds + "|" + mode + "|" + attachmentDocIds
                        + "|" + (request.modelId() == null ? "" : request.modelId().trim()));
        SseEmitter replay = beginIdempotency(userId, requestId, idemHash);
        if (replay != null) {
            return replay;
        }

        try {
            ensureCapacity(userId);
        } catch (RuntimeException ex) {
            idempotencyService.abandon(userId, requestId);
            throw ex;
        }

        MessageService.Round round;
        try {
            round = messageService.createRound(conversation, userId, content, kbIds);
        } catch (RuntimeException ex) {
            streamGuard.release(userId);
            idempotencyService.abandon(userId, requestId);
            throw ex;
        }

        // 用户开启长期记忆后，用本地规则抽取偏好/事实/约束；失败不影响对话主流程
        memoryService.capture(userId, conversationId, round.userMessage().getId(), content);

        return startStream(userId, conversationId, content, kbIds, attachmentDocIds, allowedTools, mode, decision,
                customModel, memories, contextPlan, round.userMessage(), round.assistantMessage(),
                requestId, idemHash, traceId, conversation.getWorkspaceNodeId());
    }

    /**
     * 重新生成：复用原助手消息，流结束后写入 {@code versionNo+1} 的新版本，旧版本保留。
     */
    public SseEmitter regenerate(AuthPrincipal principal,
                                 String messageId,
                                 RegenerateRequest request,
                                 String requestId,
                                 String traceId) {
        validateRequestId(requestId);
        String userId = principal.userId();
        MessageService.OwnedMessage owned = messageService.requireOwned(userId, messageId);
        Message assistant = owned.message();
        if (!Message.ROLE_ASSISTANT.equals(assistant.getRole())) {
            throw new BusinessException(ErrorCode.MESSAGE_STATE_INVALID, "仅助手消息可重新生成");
        }
        if (Message.STATUS_PENDING.equals(assistant.getStatus())
                || Message.STATUS_STREAMING.equals(assistant.getStatus())) {
            throw new BusinessException(ErrorCode.MESSAGE_STATE_INVALID, "消息仍在生成中");
        }
        if (!StringUtils.hasText(assistant.getReplyTo())) {
            throw new BusinessException(ErrorCode.MESSAGE_STATE_INVALID, "缺少对应的用户消息");
        }
        Message userMessage = messageService.requireMessage(assistant.getReplyTo());
        if (!assistant.getConversationId().equals(userMessage.getConversationId())) {
            throw new BusinessException(ErrorCode.MESSAGE_STATE_INVALID);
        }
        String content = userMessage.getContent() == null ? "" : userMessage.getContent().trim();
        if (content.isEmpty()) {
            throw new BusinessException(ErrorCode.TEXT_INVALID, "原始问题内容为空，无法重新生成");
        }

        Conversation conversation = owned.conversation();
        List<String> kbIds = normalizeKbIds(conversation.getLastKbIds());
        String mode = resolveMode(request == null ? null : request.mode(), conversation.getDefaultMode());
        RouteDecision decision = decideRoute(principal, mode, kbIds, content, 0, traceId);
        if (conversation.getWorkspaceNodeId() != null && !ROUTE_FAST.equals(mode)) {
            decision = new RouteDecision(ROUTE_DEEP, "workspace_bound", 1.0);
        }
        List<String> allowedTools = resolveAllowedTools(principal, decision);

        // 重新生成时排除当前助手消息本身，避免把待重写的内容当作历史
        ContextWindowService.Plan contextPlan = contextWindowService.prepare(
                conversation, assistant.getId(), content, contextPolicy());

        List<MemoryVO> memories = memoryService.searchForInjection(userId, content, 5);
        String idemHash = idempotencyService.hash("regenerate|" + messageId + "|" + mode);
        SseEmitter replay = beginIdempotency(userId, requestId, idemHash);
        if (replay != null) {
            return replay;
        }

        try {
            ensureCapacity(userId);
        } catch (RuntimeException ex) {
            idempotencyService.abandon(userId, requestId);
            throw ex;
        }
        try {
            messageService.markPending(assistant.getId());
        } catch (RuntimeException ex) {
            streamGuard.release(userId);
            idempotencyService.abandon(userId, requestId);
            throw ex;
        }

        return startStream(userId, conversation.getId(), content, kbIds, List.of(), allowedTools, mode, decision,
                null, memories, contextPlan, userMessage, assistant, requestId, idemHash, traceId,
                conversation.getWorkspaceNodeId());
    }

    /**
     * 停止生成：只对运行中的任务生效，已结束或不属于当前用户时返回 {@code stopped=false}。
     */
    public StopVO stop(AuthPrincipal principal, String messageId) {
        messageService.requireOwned(principal.userId(), messageId);
        boolean stopped = streamRegistry.cancel(messageId, principal.userId());
        return new StopVO(stopped, messageId);
    }

    private SseEmitter startStream(String userId,
                                   String conversationId,
                                   String content,
                                   List<String> kbIds,
                                   List<String> attachmentDocIds,
                                   List<String> allowedTools,
                                   String mode,
                                   RouteDecision decision,
                                   ModelConfigService.ModelRuntime customModel,
                                   List<MemoryVO> memories,
                                   ContextWindowService.Plan contextPlan,
                                   Message userMessage,
                                   Message assistant,
                                   String requestId,
                                   String idemHash,
                                   String traceId,
                                   String workspaceFolderId) {
        SseEmitter emitter = new SseEmitter(streamTimeoutMillis());
        ModelRouter.ModelDecision modelDecision;
        if (customModel != null) {
            // 显式选择自定义模型时跳过两档路由，模型名、地址与密钥都由配置决定
            modelDecision = new ModelRouter.ModelDecision(customModel.modelName(), "custom", 0, "custom_model");
        } else {
            modelDecision = modelRouter.decide(
                    decision.route(), decision.reason(), content, kbIds, attachmentDocIds.size(), allowedTools);
        }
        log.info("模型路由 route={} tier={} model={} complexity={} reason={}",
                decision.route(), modelDecision.tier(), modelDecision.model(),
                modelDecision.complexity(), modelDecision.reason());
        StreamContext context = new StreamContext(
                emitter, userId, conversationId, content, kbIds, attachmentDocIds, allowedTools, mode,
                modelDecision.model(), customModel == null ? null : customModel.baseUrl(),
                customModel == null ? null : customModel.apiKey(),
                decision, memories, contextPlan, userMessage, assistant,
                requestId, idemHash, traceId, workspaceFolderId);
        emitter.onTimeout(context::cancelByDisconnect);
        emitter.onError(ex -> context.cancelByDisconnect());
        streamRegistry.register(assistant.getId(), userId, context::requestStop);
        try {
            streamExecutor.execute(() -> run(context));
        } catch (RuntimeException ex) {
            streamRegistry.unregister(assistant.getId());
            streamGuard.release(userId);
            throw ex;
        }
        return emitter;
    }

    private void validateRequestId(String requestId) {
        if (!StringUtils.hasText(requestId) || !REQUEST_ID_PATTERN.matcher(requestId).matches()) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "X-Request-Id 需为 8-64 位字母、数字、下划线或短横线");
        }
    }

    /**
     * 抢占幂等记录：首次请求继续执行，已完成的重放帧序列，同键不同体或处理中直接拒绝。
     *
     * @return 重放用的 {@link SseEmitter}，首次请求返回 {@code null}
     */
    private SseEmitter beginIdempotency(String userId, String requestId, String idemHash) {
        IdempotencyService.Begin begin = idempotencyService.begin(userId, requestId, idemHash);
        return switch (begin.outcome()) {
            case PROCEED -> null;
            case CONFLICT -> throw new BusinessException(ErrorCode.IDEMPOTENT_CONFLICT);
            case IN_PROGRESS -> throw new BusinessException(ErrorCode.IDEMPOTENT_IN_PROGRESS);
            case REPLAY -> replayStream(begin.frames());
        };
    }

    /**
     * 重放首次请求的 SSE 帧，并标记 {@code X-Idempotent-Replay}，让客户端可区分真实生成。
     */
    private SseEmitter replayStream(List<IdempotencyService.SseFrame> frames) {
        markReplayHeader();
        SseEmitter emitter = new SseEmitter(streamTimeoutMillis());
        SseEventWriter writer = new SseEventWriter(emitter, objectMapper);
        try {
            if (frames != null) {
                for (IdempotencyService.SseFrame frame : frames) {
                    writer.sendRaw(frame.id(), frame.event(), frame.data());
                }
            }
            emitter.complete();
            log.info("SSE 幂等重放 frames={}", frames == null ? 0 : frames.size());
        } catch (IOException | RuntimeException ex) {
            log.warn("SSE 幂等重放失败，直接结束连接", ex);
            try {
                emitter.completeWithError(ex);
            } catch (RuntimeException ignored) {
                // 连接已关闭，无需再处理
            }
        }
        return emitter;
    }

    private void markReplayHeader() {
        RequestAttributes attributes = RequestContextHolder.getRequestAttributes();
        if (attributes instanceof ServletRequestAttributes servlet) {
            servlet.getResponse().setHeader("X-Idempotent-Replay", "true");
        }
    }

    /**
     * 每日配额 + 并发槽位，两者都通过后才允许落库和生成。
     */
    private void ensureCapacity(String userId) {
        User user = userService.findById(userId);
        int dailyQuota = user == null || user.getDailyTokenQuota() == null ? 0 : user.getDailyTokenQuota();
        quotaService.ensureAvailable(userId, dailyQuota);
        if (!streamGuard.tryAcquire(userId)) {
            throw new BusinessException(ErrorCode.CONCURRENT_LIMIT);
        }
    }

    private void run(StreamContext ctx) {
        String traceId = StringUtils.hasText(ctx.traceId) ? ctx.traceId : Ulid.generate();
        MDC.put(Result.TRACE_ID_MDC_KEY, traceId);
        long startedAt = System.currentTimeMillis();
        long heartbeatMillis = Math.max(1000, properties.agent().heartbeat().toMillis());
        IdempotencyService.FrameCollector collector = new IdempotencyService.FrameCollector();
        SseEventWriter writer = new SseEventWriter(ctx.emitter, objectMapper, collector::add);
        ScheduledFuture<?> heartbeat = heartbeatScheduler.scheduleAtFixedRate(
                writer::ping, heartbeatMillis, heartbeatMillis, TimeUnit.MILLISECONDS);

        StringBuilder answer = new StringBuilder();
        AtomicInteger firstTokenMs = new AtomicInteger(-1);
        AtomicInteger inputTokens = new AtomicInteger();
        AtomicInteger outputTokens = new AtomicInteger();
        AtomicBoolean memoryEmitted = new AtomicBoolean();
        List<MessageService.CitationRef> citations = new ArrayList<>();
        // 超时工具统一在回答末尾补说明，避免打断上游 token 顺序
        List<String> timedOutTools = new ArrayList<>();
        ToolCallTracker toolTracker = new ToolCallTracker(toolTimeoutMillis());
        boolean completed = false;
        String assistantId = ctx.assistant.getId();

        try {
            writer.send("start", new SsePayloads.Start(
                    ctx.requestId, assistantId, ctx.conversationId, null,
                    ctx.decision.route(), ctx.mode, ctx.model, startedAt));
            writer.send("route", new SsePayloads.Route(
                    ctx.decision.route(), ctx.decision.reason(), ctx.decision.confidence()));

            // 记忆注入事件：仅在确有注入时发送，位于首个 token 之前，契约 §11.9
            if (!ctx.memories.isEmpty()) {
                writer.send("memory", new SsePayloads.Memory(toMemoryItems(ctx.memories)));
                memoryEmitted.set(true);
            }

            AgentStreamRequest upstream = new AgentStreamRequest(
                    ctx.requestId, ctx.userId, ctx.conversationId,
                    ctx.userMessage.getId(), assistantId,
                    ctx.content, ctx.kbIds, ctx.mode, ctx.decision.route(), ctx.model, traceId,
                    ctx.attachmentDocIds, ctx.allowedTools, toMemorySnippets(ctx.memories),
                    ctx.contextPlan.summary(), toHistory(ctx.contextPlan), ctx.baseUrl, ctx.apiKey,
                    ctx.workspaceFolderId);

            AgentUsage usage = agentStreamClient.stream(upstream, new AgentEventSink() {
                @Override
                public void onToken(String delta) {
                    onToken(delta, false);
                }

                @Override
                public void onToken(String delta, boolean reasoning) {
                    if (ctx.cancelled.get()) {
                        throw new ClientGoneException();
                    }
                    if (!StringUtils.hasText(delta)) {
                        return;
                    }
                    // 思考过程仅透传给前端折叠展示，不计入回答正文与首字耗时
                    if (reasoning) {
                        writer.sendUnchecked("token", new SsePayloads.Token(delta, true));
                        return;
                    }
                    if (firstTokenMs.get() < 0) {
                        firstTokenMs.set(elapsed(startedAt));
                    }
                    answer.append(delta);
                    writer.sendUnchecked("token", new SsePayloads.Token(delta));
                }

                @Override
                public void onCitation(AgentCitation citation) {
                    if (ctx.cancelled.get()) {
                        throw new ClientGoneException();
                    }
                    citations.add(new MessageService.CitationRef(
                            citation.index(), citation.docId(), citation.chunkId(), citation.parentId(),
                            null, citation.title(), citation.page(), citation.score(), citation.snippet()));
                    writer.sendUnchecked("citation", new SsePayloads.Citation(
                            citation.index(), citation.docId(), citation.chunkId(), citation.parentId(),
                            citation.title(), citation.page(), citation.score(), citation.snippet(),
                            citation.headingPath()));
                }

                @Override
                public void onToolCall(AgentToolCall call) {
                    if (ctx.cancelled.get()) {
                        throw new ClientGoneException();
                    }
                    toolTracker.start(call.callId(), call.tool(), call.server(),
                            digestOf(call.arguments()), System.currentTimeMillis());
                    writer.sendUnchecked("tool_call", new SsePayloads.ToolCall(
                            call.callId(), call.tool(), call.server(), call.arguments(), call.startedAt()));
                }

                @Override
                public void onToolResult(AgentToolResult result) {
                    if (ctx.cancelled.get()) {
                        throw new ClientGoneException();
                    }
                    ToolCallTracker.Verdict verdict = toolTracker.resolve(
                            result.callId(), result.tool(), result.status(), result.durationMs(),
                            System.currentTimeMillis());
                    String summary = verdict.timedOut()
                            ? timeoutSummary(result.tool(), result.summary())
                            : result.summary();
                    String errorCode = verdict.timedOut()
                            ? verdict.errorCode() : result.errorCode();
                    writer.sendUnchecked("tool_result", new SsePayloads.ToolResult(
                            verdict.callId(), verdict.tool(), verdict.status(), verdict.durationMs(),
                            summary, result.truncated(), errorCode));
                    recordToolLog(ctx, traceId, verdict, summary);
                    if (verdict.timedOut()) {
                        timedOutTools.add(verdict.tool());
                    }
                }

                @Override
                public void onUsage(int in, int out) {
                    inputTokens.set(in);
                    outputTokens.set(out);
                }

                @Override
                public void onWorkspaceChange(com.agenthub.chat.agent.AgentWorkspaceChange change) {
                    if (ctx.cancelled.get()) {
                        throw new ClientGoneException();
                    }
                    writer.sendUnchecked("workspace_change", new SsePayloads.WorkspaceChange(
                            change.changeId(), change.conversationId(), change.op(),
                            change.path(), change.status(), change.additions(),
                            change.deletions(), change.revertible()));
                }

                @Override
                public void onMemory(List<AgentMemory> memories) {
                    // 本地注入已发过则跳过，避免重复；上游自行注入时以首帧为准
                    if (ctx.cancelled.get() || memoryEmitted.get()
                            || memories == null || memories.isEmpty()) {
                        return;
                    }
                    memoryEmitted.set(true);
                    writer.sendUnchecked("memory", new SsePayloads.Memory(memories.stream()
                            .limit(INJECT_LIMIT)
                            .map(m -> new SsePayloads.MemoryItem(m.id(), m.type(), m.key(),
                                    truncate(m.value(), INJECT_VALUE_MAX)))
                            .toList()));
                }
            });
            if (usage != null) {
                inputTokens.set(usage.inputTokens());
                outputTokens.set(usage.outputTokens());
            }

            // 流结束时仍未返回的工具调用统一收尾：超时落库并在回答中补说明
            for (ToolCallTracker.Verdict leftover : toolTracker.drain(System.currentTimeMillis())) {
                String leftoverSummary = leftover.timedOut()
                        ? timeoutSummary(leftover.tool(), null) : "工具未返回结果，已跳过";
                writer.sendUnchecked("tool_result", new SsePayloads.ToolResult(
                        leftover.callId(), leftover.tool(), leftover.status(), leftover.durationMs(),
                        leftoverSummary, false, leftover.errorCode()));
                recordToolLog(ctx, traceId, leftover, leftoverSummary);
                if (leftover.timedOut()) {
                    timedOutTools.add(leftover.tool());
                }
            }

            for (String tool : timedOutTools) {
                String note = TIMEOUT_NOTE_PREFIX + tool + " 超过 "
                        + toolTimeoutMillis() / 1000 + " 秒未返回结果，已跳过其结果继续回答。";
                answer.append(note);
                writer.sendUnchecked("token", new SsePayloads.Token(note));
            }

            int tokensIn = inputTokens.get() > 0 ? inputTokens.get() : TokenEstimator.estimate(ctx.content);
            int tokensOut = outputTokens.get() > 0 ? outputTokens.get() : TokenEstimator.estimate(answer.toString());
            int latency = elapsed(startedAt);

            writer.send("usage", new SsePayloads.Usage(tokensIn, tokensOut, 0));
            messageService.finalizeAssistant(ctx.assistant, answer.toString(),
                    ctx.decision.route(), ctx.model, tokensIn, tokensOut,
                    latency, Math.max(0, firstTokenMs.get()), "stop", Message.STATUS_COMPLETED, null,
                    citations);
            // 把回答里的代码块归集到用户工作空间，异步执行以免拖慢收尾，失败也不影响本轮对话
            String answerText = answer.toString();
            streamExecutor.execute(() -> workspaceArtifactService.capture(
                    ctx.userId, ctx.conversationId, answerText));
            quotaService.record(ctx.userId, tokensIn, tokensOut);

            writer.send("done", new SsePayloads.Done("stop", latency, assistantId, tokensIn, tokensOut));
            completed = true;
            ctx.emitter.complete();
            log.info("SSE 完成 conversationId={} messageId={} route={} tokens={}/{} durationMs={}",
                    ctx.conversationId, assistantId, ctx.decision.route(), tokensIn, tokensOut, latency);
        } catch (ClientGoneException ex) {
            int latency = elapsed(startedAt);
            persistQuietly(ctx, answer.toString(), "cancelled", Message.STATUS_INTERRUPTED, null,
                    firstTokenMs.get(), inputTokens.get(), outputTokens.get(), latency, citations);
            // 主动停止时连接仍在，补发 done 让前端正常收尾；客户端断开则直接关闭
            if (ctx.stopRequested.get()) {
                try {
                    writer.send("done", new SsePayloads.Done("cancelled", latency, assistantId,
                            inputTokens.get(), outputTokens.get()));
                } catch (Exception ignored) {
                    log.debug("停止后 done 事件写入失败 messageId={}", assistantId);
                }
            }
            completeQuietly(ctx);
            log.info("SSE 生成中止 conversationId={} messageId={} stoppedByUser={} durationMs={}",
                    ctx.conversationId, assistantId, ctx.stopRequested.get(), latency);
        } catch (Exception ex) {
            int latency = elapsed(startedAt);
            SsePayloads.Error error = toErrorEvent(ex);
            log.error("SSE 生成失败 conversationId={} messageId={}", ctx.conversationId, assistantId, ex);
            try {
                writer.send("error", error);
            } catch (Exception sendFailure) {
                log.debug("错误事件写入失败 messageId={}", assistantId);
            }
            persistQuietly(ctx, answer.toString(), "error", Message.STATUS_FAILED,
                    String.valueOf(error.code()), firstTokenMs.get(),
                    inputTokens.get(), outputTokens.get(), latency, citations);
            try {
                writer.send("done", new SsePayloads.Done("error", latency, assistantId,
                        inputTokens.get(), outputTokens.get()));
            } catch (Exception ignored) {
                // 连接已断开时由 finally 清理
            }
            completeQuietly(ctx);
        } finally {
            heartbeat.cancel(false);
            streamRegistry.unregister(ctx.assistant.getId());
            streamGuard.release(ctx.userId);
            MDC.remove(Result.TRACE_ID_MDC_KEY);
            // 只有完整结束的流才允许重放；中断/失败清理记录，允许客户端重试
            if (completed) {
                idempotencyService.completeSse(ctx.userId, ctx.requestId, ctx.idemHash, collector.frames());
            } else {
                idempotencyService.abandon(ctx.userId, ctx.requestId);
            }
        }
    }

    private List<SsePayloads.MemoryItem> toMemoryItems(List<MemoryVO> memories) {
        return memories.stream()
                .limit(INJECT_LIMIT)
                .map(m -> new SsePayloads.MemoryItem(m.id(), m.type(), m.key(),
                        truncate(m.value(), INJECT_VALUE_MAX)))
                .toList();
    }

    /** 上下文预算参数，配置缺省时回落到契约默认值 */
    private ContextWindowService.Policy contextPolicy() {
        AppProperties.Agent agent = properties.agent();
        AppProperties.Agent.Context context = agent == null ? null : agent.context();
        if (context == null) {
            return ContextWindowService.Policy.DEFAULT;
        }
        return new ContextWindowService.Policy(context.budgetTokens(), context.recentRounds(),
                context.triggerTokens(), context.summaryMaxTokens());
    }

    private long toolTimeoutMillis() {
        AppProperties.Agent agent = properties.agent();
        if (agent == null || agent.toolTimeout() == null || agent.toolTimeout().isNegative()
                || agent.toolTimeout().isZero()) {
            return DEFAULT_TOOL_TIMEOUT_MS;
        }
        return agent.toolTimeout().toMillis();
    }

    /**
     * SSE 连接超时：0 表示不限制，任务只受 token 配额约束，避免长任务被固定时长截断。
     */
    private long streamTimeoutMillis() {
        AppProperties.Agent agent = properties.agent();
        if (agent == null || agent.streamTimeout() == null || agent.streamTimeout().isNegative()
                || agent.streamTimeout().isZero()) {
            return 0L;
        }
        return agent.streamTimeout().toMillis();
    }

    private List<AgentHistoryMessage> toHistory(ContextWindowService.Plan plan) {
        if (plan == null || plan.history() == null || plan.history().isEmpty()) {
            return List.of();
        }
        return plan.history().stream()
                .map(item -> new AgentHistoryMessage(item.role(), item.content()))
                .toList();
    }

    private String digestOf(java.util.Map<String, Object> arguments) {
        if (arguments == null || arguments.isEmpty()) {
            return "";
        }
        try {
            return truncate(objectMapper.writeValueAsString(arguments), 500);
        } catch (com.fasterxml.jackson.core.JsonProcessingException ex) {
            return "";
        }
    }

    /** 工具超时的统一说明，既回传给前端时间线，也随回答正文落库 */
    private String timeoutSummary(String tool, String upstreamSummary) {
        String base = StringUtils.hasText(upstreamSummary) ? upstreamSummary : "未获取到工具结果";
        return "工具超时：" + (tool == null ? "未知工具" : tool) + " 超过 "
                + toolTimeoutMillis() / 1000 + " 秒未返回（" + base + "）";
    }

    private void recordToolLog(StreamContext ctx,
                               String traceId,
                               ToolCallTracker.Verdict verdict,
                               String summary) {
        toolCallLogService.record(new ToolCallLogService.Record(
                traceId, ctx.userId, ctx.conversationId, ctx.assistant.getId(),
                verdict.server(), verdict.tool(), verdict.callId(), verdict.argsDigest(),
                truncate(summary, 500), verdict.status(), verdict.durationMs(), verdict.errorCode()));
    }

    private List<String> toMemorySnippets(List<MemoryVO> memories) {
        if (memories.isEmpty()) {
            return List.of();
        }
        return memories.stream()
                .limit(INJECT_LIMIT)
                .map(m -> m.key() + "：" + truncate(m.value(), INJECT_VALUE_MAX))
                .toList();
    }

    private String truncate(String value, int max) {
        if (value == null) {
            return "";
        }
        return value.length() <= max ? value : value.substring(0, max);
    }

    private void persistQuietly(StreamContext ctx,
                                String content,
                                String finishReason,
                                String status,
                                String errorCode,
                                int firstTokenMs,
                                int tokensIn,
                                int tokensOut,
                                int latency,
                                List<MessageService.CitationRef> citations) {
        try {
            int in = tokensIn > 0 ? tokensIn : TokenEstimator.estimate(ctx.content);
            int out = tokensOut > 0 ? tokensOut : TokenEstimator.estimate(content);
            messageService.finalizeAssistant(ctx.assistant, content,
                    ctx.decision.route(), ctx.model, in, out, latency,
                    Math.max(0, firstTokenMs), finishReason, status, errorCode, citations);
        } catch (Exception ex) {
            log.error("消息落库失败 messageId={}", ctx.assistant.getId(), ex);
        }
    }

    private void completeQuietly(StreamContext ctx) {
        try {
            ctx.emitter.complete();
        } catch (RuntimeException ex) {
            log.debug("SSE 关闭时连接已释放");
        }
    }

    private SsePayloads.Error toErrorEvent(Exception ex) {
        if (ex instanceof BusinessException business) {
            if (business.getErrorCode() == ErrorCode.AGENT_UNAVAILABLE) {
                return new SsePayloads.Error(ErrorCode.AGENT_UNAVAILABLE.getCode(),
                        ErrorCode.AGENT_UNAVAILABLE.getMessage(), true);
            }
            return new SsePayloads.Error(ErrorCode.AGENT_EXECUTION_FAILED.getCode(),
                    business.getMessage(), true);
        }
        return new SsePayloads.Error(ErrorCode.AGENT_EXECUTION_FAILED.getCode(),
                ErrorCode.AGENT_EXECUTION_FAILED.getMessage(), true);
    }

    /** 解析自定义模型；未指定时返回 null，沿用模型路由。 */
    private ModelConfigService.ModelRuntime resolveCustomModel(String userId, String modelId) {
        return StringUtils.hasText(modelId) ? modelConfigService.runtime(modelId.trim(), userId) : null;
    }

    /**
     * 模式：请求优先，其次会话默认，最后 auto。
     */
    private String resolveMode(String requested, String conversationDefault) {
        String mode = StringUtils.hasText(requested) ? requested.trim()
                : (StringUtils.hasText(conversationDefault) ? conversationDefault : "auto");
        if (!"auto".equals(mode) && !ROUTE_FAST.equals(mode) && !ROUTE_DEEP.equals(mode)) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "mode 仅支持 auto、fast、deep");
        }
        return mode;
    }

    /**
     * 意图路由：手动模式与选库直接决定路径；auto 模式优先调用智能面分类器，
     * 失败时回退本地规则，避免分类器成为单点。
     */
    private RouteDecision decideRoute(AuthPrincipal principal, String mode, List<String> kbIds, String content,
                                      int attachmentCount, String traceId) {
        if (ROUTE_FAST.equals(mode)) {
            return new RouteDecision(ROUTE_FAST, "manual", 1.0);
        }
        // 熔断期间强制快路径：不调分类器、不带检索与工具（04 §12.1）
        if (!healthMonitor.isDeepAvailable()) {
            log.info("智能面熔断中，本轮降级为快路径 mode={} traceId={}", mode, traceId);
            return new RouteDecision(ROUTE_FAST, "degraded", 1.0);
        }
        if (ROUTE_DEEP.equals(mode)) {
            return new RouteDecision(ROUTE_DEEP, "manual", 1.0);
        }
        if (!kbIds.isEmpty()) {
            return new RouteDecision(ROUTE_DEEP, "selected_kb", 1.0);
        }
        if (agentRouteClient != null) {
            try {
                // 工具数按启用服务上已授权的工具实时统计，为 0 时智能面不判 tool_task
                int allowedToolCount = mcpServerService.countAuthorizedTools(
                        principal.userId(), principal.role());
                AgentRouteDecision remote = agentRouteClient.decide(new AgentRouteQuery(
                        content, false, attachmentCount, allowedToolCount, traceId));
                return new RouteDecision(remote.route(), remote.reason(), remote.confidence());
            } catch (RuntimeException ex) {
                log.warn("智能面意图路由失败，回退本地规则: {}", ex.getMessage());
            }
        }
        return content.length() >= 40
                ? new RouteDecision(ROUTE_DEEP, "classifier", 0.66)
                : new RouteDecision(ROUTE_FAST, "rule_fallback", 1.0);
    }

    /**
     * 深度路径才需要工具清单；解析失败按无工具处理，不阻断主流程（docs/04 §9.5）。
     */
    private List<String> resolveAllowedTools(AuthPrincipal principal, RouteDecision decision) {
        if (!ROUTE_DEEP.equals(decision.route())) {
            return List.of();
        }
        try {
            return mcpServerService.authorizedToolNames(principal.userId(), principal.role());
        } catch (RuntimeException ex) {
            log.warn("工具授权清单解析失败，本轮不启用工具: {}", ex.getMessage());
            return List.of();
        }
    }

    private List<String> normalizeKbIds(List<String> kbIds) {
        List<String> raw = kbIds == null ? List.of() : kbIds;
        List<String> ids = raw.stream()
                .map(id -> id == null ? "" : id.trim())
                .filter(StringUtils::hasText)
                .distinct()
                .toList();
        if (ids.size() > KB_MAX) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "知识库最多选择 3 个");
        }
        return ids;
    }

    private int elapsed(long startedAt) {
        return (int) (System.currentTimeMillis() - startedAt);
    }

    private record RouteDecision(String route, String reason, double confidence) {
    }

    private static final class StreamContext {

        private final SseEmitter emitter;
        private final String userId;
        private final String conversationId;
        private final String content;
        private final List<String> kbIds;
        private final List<String> attachmentDocIds;
        private final List<String> allowedTools;
        private final String mode;
        private final String model;
        private final String baseUrl;
        private final String apiKey;
        private final RouteDecision decision;
        private final List<MemoryVO> memories;
        private final ContextWindowService.Plan contextPlan;
        private final Message userMessage;
        private final Message assistant;
        private final String requestId;
        private final String idemHash;
        private final String traceId;
        private final String workspaceFolderId;
        private final AtomicBoolean cancelled = new AtomicBoolean();
        private final AtomicBoolean stopRequested = new AtomicBoolean();

        private StreamContext(SseEmitter emitter,
                              String userId,
                              String conversationId,
                              String content,
                              List<String> kbIds,
                              List<String> attachmentDocIds,
                              List<String> allowedTools,
                              String mode,
                              String model,
                              String baseUrl,
                              String apiKey,
                              RouteDecision decision,
                              List<MemoryVO> memories,
                              ContextWindowService.Plan contextPlan,
                              Message userMessage,
                              Message assistant,
                              String requestId,
                              String idemHash,
                              String traceId,
                              String workspaceFolderId) {
            this.emitter = emitter;
            this.userId = userId;
            this.conversationId = conversationId;
            this.content = content;
            this.kbIds = kbIds;
            this.attachmentDocIds = attachmentDocIds;
            this.allowedTools = allowedTools == null ? List.of() : allowedTools;
            this.mode = mode;
            this.model = model;
            this.baseUrl = baseUrl;
            this.apiKey = apiKey;
            this.decision = decision;
            this.memories = memories == null ? List.of() : memories;
            this.contextPlan = contextPlan;
            this.userMessage = userMessage;
            this.assistant = assistant;
            this.requestId = requestId;
            this.idemHash = idemHash;
            this.traceId = traceId;
            this.workspaceFolderId = workspaceFolderId;
        }

        /** 客户端断开或超时：只需中止上游，落库为 interrupted。 */
        private void cancelByDisconnect() {
            cancelled.set(true);
        }

        /** 用户调用停止接口：中止上游，并在落库后补发 done 帧。 */
        private void requestStop() {
            stopRequested.set(true);
            cancelled.set(true);
        }
    }
}
