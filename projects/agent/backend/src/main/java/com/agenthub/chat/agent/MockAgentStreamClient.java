package com.agenthub.chat.agent;

import com.agenthub.attachment.entity.Document;
import com.agenthub.attachment.mapper.DocumentMapper;
import com.agenthub.common.error.BusinessException;
import com.agenthub.common.error.ErrorCode;
import com.agenthub.common.util.TokenEstimator;
import com.agenthub.knowledge.entity.ChunkMeta;
import com.agenthub.knowledge.mapper.ChunkMetaMapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 内置模拟上游，用于 Python 智能面就绪前联调 SSE 协议。
 *
 * <p>按 40ms 间隔分片推送，模拟真实逐字延迟。为了让引用定位与工具超时链路可联调：
 * 选了知识库时从该库取一个真实切片生成 {@code citation}；问题包含「工具」时模拟一次工具调用，
 * 包含「工具超时」时模拟 11 秒不返回，验证控制面的超时判定与落库。</p>
 */
@Component
@ConditionalOnProperty(prefix = "agenthub.agent", name = "mock-enabled", havingValue = "true", matchIfMissing = true)
public class MockAgentStreamClient implements AgentStreamClient {

    private static final Logger log = LoggerFactory.getLogger(MockAgentStreamClient.class);
    private static final int CHUNK_SIZE = 6;
    private static final long CHUNK_INTERVAL_MS = 40L;
    private static final long SLOW_TOOL_MS = 11_000L;
    private static final long FAST_TOOL_MS = 120L;
    private static final String MOCK_TOOL = "mock.lookup";

    private final ChunkMetaMapper chunkMetaMapper;
    private final DocumentMapper documentMapper;

    public MockAgentStreamClient(ChunkMetaMapper chunkMetaMapper, DocumentMapper documentMapper) {
        this.chunkMetaMapper = chunkMetaMapper;
        this.documentMapper = documentMapper;
    }

    @Override
    public AgentUsage stream(AgentStreamRequest request, AgentEventSink sink) {
        MockCitation citation = emitCitation(request, sink);
        ToolDecision tool = emitTool(request, sink);
        String answer = buildAnswer(request, citation, tool);
        int inputTokens = TokenEstimator.estimate(request.content());
        int outputTokens = TokenEstimator.estimate(answer);

        try {
            for (int offset = 0; offset < answer.length(); offset += CHUNK_SIZE) {
                Thread.sleep(CHUNK_INTERVAL_MS);
                sink.onToken(answer.substring(offset, Math.min(answer.length(), offset + CHUNK_SIZE)));
            }
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new BusinessException(ErrorCode.AGENT_EXECUTION_FAILED, "生成已被取消");
        }

        sink.onUsage(inputTokens, outputTokens);
        log.debug("Mock 流完成 requestId={} tokens={}/{} history={} summary={}",
                request.requestId(), inputTokens, outputTokens,
                request.history() == null ? 0 : request.history().size(),
                StringUtils.hasText(request.summary()));
        return new AgentUsage(inputTokens, outputTokens);
    }

    /** 选了知识库时取一条真实子切片作为引用，便于前端角标定位到具体切片 */
    private MockCitation emitCitation(AgentStreamRequest request, AgentEventSink sink) {
        if (request.kbIds() == null || request.kbIds().isEmpty()) {
            return null;
        }
        try {
            List<ChunkMeta> chunks = chunkMetaMapper.selectList(Wrappers.<ChunkMeta>lambdaQuery()
                    .in(ChunkMeta::getKbId, request.kbIds())
                    .eq(ChunkMeta::getLevel, ChunkMeta.LEVEL_CHILD)
                    .eq(ChunkMeta::getEnabled, 1)
                    .orderByAsc(ChunkMeta::getCreatedAt)
                    .last("LIMIT 1"));
            if (chunks.isEmpty()) {
                return null;
            }
            ChunkMeta chunk = chunks.get(0);
            Document document = documentMapper.selectById(chunk.getDocId());
            String title = document == null ? "知识库切片" : document.getName();
            String snippet = chunk.getContent() == null ? "" : chunk.getContent().replaceAll("\\s+", " ").trim();
            if (snippet.length() > 120) {
                snippet = snippet.substring(0, 120) + "…";
            }
            sink.onCitation(new AgentCitation(1, chunk.getDocId(), chunk.getChunkId(),
                    chunk.getParentId(), title, chunk.getPageStart(), 0.92, snippet,
                    chunk.getHeadingPath()));
            return new MockCitation(title, snippet);
        } catch (RuntimeException ex) {
            log.debug("Mock 引用生成失败", ex);
            return null;
        }
    }

    /** 「工具」触发一次模拟调用；「工具超时」模拟 11 秒未返回，交给控制面判定超时 */
    private ToolDecision emitTool(AgentStreamRequest request, AgentEventSink sink) {
        String content = request.content() == null ? "" : request.content();
        if (!content.toLowerCase(Locale.ROOT).contains("工具")) {
            return ToolDecision.NONE;
        }
        boolean slow = content.contains("超时");
        String callId = "call_mock_" + System.currentTimeMillis();
        long startedAt = System.currentTimeMillis();
        sink.onToolCall(new AgentToolCall(callId, MOCK_TOOL, "mock",
                Map.of("query", content.length() > 40 ? content.substring(0, 40) : content), startedAt));
        long cost = slow ? SLOW_TOOL_MS : FAST_TOOL_MS;
        try {
            Thread.sleep(cost);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new BusinessException(ErrorCode.AGENT_EXECUTION_FAILED, "生成已被取消");
        }
        sink.onToolResult(new AgentToolResult(callId, MOCK_TOOL, "success", (int) cost,
                slow ? "模拟工具长时间未返回" : "模拟工具返回结果", false, null));
        return new ToolDecision(true, MOCK_TOOL, slow);
    }

    private String buildAnswer(AgentStreamRequest request, MockCitation citation, ToolDecision tool) {
        String echo = request.content().length() > 60
                ? request.content().substring(0, 60) + "…"
                : request.content();
        String routeLabel = "deep".equals(request.route()) ? "深度" : "快速";
        int attachmentCount = request.attachmentDocIds() == null ? 0 : request.attachmentDocIds().size();
        String attachmentNote = attachmentCount == 0 ? "" : "（已关联 " + attachmentCount + " 个附件）";
        int memoryCount = request.memorySnippets() == null ? 0 : request.memorySnippets().size();
        String memoryNote = memoryCount == 0 ? "" : "（已注入 " + memoryCount + " 条长期记忆）";
        int historyCount = request.history() == null ? 0 : request.history().size();
        String summaryNote = StringUtils.hasText(request.summary())
                ? "（已携带摘要 " + request.summary().length() + " 字符）" : "（无摘要）";
        String contextNote = "（已携带 " + historyCount + " 条历史消息，" + summaryNote + "）";
        String citationNote = citation == null ? "" : "\n\n参考 [1]《" + citation.title() + "》：" + citation.snippet();
        String toolNote = tool.requested()
                ? "\n\n模拟工具 " + tool.name() + (tool.slow() ? " 耗时超过 10 秒，已按超时处理。" : " 调用完成。")
                : "";
        return "（本地模拟回答，" + routeLabel + "路径" + attachmentNote + memoryNote + "）已收到你的问题：「" + echo + "」。\n\n"
                + contextNote + "\n\n"
                + "当前 Java 控制面已打通鉴权、会话落库、上下文预算与 SSE 事件协议；"
                + "接入 Python 智能面后，这里会替换为真实的检索增强回答，并推送 [n] 引用。"
                + citationNote + toolNote;
    }

    private record MockCitation(String title, String snippet) {
    }

    private record ToolDecision(boolean requested, String name, boolean slow) {
        private static final ToolDecision NONE = new ToolDecision(false, "", false);
    }
}
