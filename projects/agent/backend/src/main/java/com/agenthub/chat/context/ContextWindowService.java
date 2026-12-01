package com.agenthub.chat.context;

import com.agenthub.common.util.TokenEstimator;
import com.agenthub.config.AppProperties;
import com.agenthub.conversation.entity.Conversation;
import com.agenthub.conversation.entity.Message;
import com.agenthub.conversation.mapper.ConversationMapper;
import com.agenthub.conversation.mapper.MessageMapper;
import com.agenthub.memory.agent.HttpMemoryAgentClient;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.List;

/**
 * 上下文预算与滚动摘要，参数见 05 §15.3。
 *
 * <p>超过触发阈值时把「最近 {@code recentRounds} 轮」之前的消息压缩成摘要，
 * 摘要与水位（已摘要的最后一条消息 ID）写入 {@code conversation.summary / summary_watermark}；
 * 摘要 + 最近消息仍超预算时继续把更早的轮次并入摘要并截断，保证请求不因超长而失败。</p>
 */
@Service
public class ContextWindowService {

    private static final Logger log = LoggerFactory.getLogger(ContextWindowService.class);

    /** 单次参与规划的最近消息上限，避免长会话全表扫描 */
    private static final int WINDOW_LIMIT = 400;
    private static final int LINE_MAX = 120;

    /**
     * @param budgetTokens     上下文预算，超出后摘要并截断
     * @param recentRounds     摘要后保留的最近轮次
     * @param triggerTokens    触发摘要的 token 阈值
     * @param summaryMaxTokens 摘要 token 上限
     */
    public record Policy(int budgetTokens, int recentRounds, int triggerTokens, int summaryMaxTokens) {

        public static final Policy DEFAULT = new Policy(8000, 6, 2800, 500);

        public Policy {
            budgetTokens = budgetTokens <= 0 ? DEFAULT.budgetTokens : budgetTokens;
            recentRounds = recentRounds <= 0 ? DEFAULT.recentRounds : recentRounds;
            triggerTokens = triggerTokens <= 0 ? DEFAULT.triggerTokens : triggerTokens;
            summaryMaxTokens = summaryMaxTokens <= 0 ? DEFAULT.summaryMaxTokens : summaryMaxTokens;
        }
    }

    public record HistoryMessage(String role, String content) {
    }

    /**
     * @param summary    本轮请求携带的滚动摘要，无摘要时为 null
     * @param watermark  已摘要的最后一条消息 ID
     * @param history    最近若干轮的历史消息（升序）
     * @param summarized 本次是否产生或更新了摘要
     */
    public record Plan(String summary,
                       String watermark,
                       List<HistoryMessage> history,
                       int estimatedTokens,
                       boolean summarized,
                       int summarizedMessages) {
    }

    private final MessageMapper messageMapper;
    private final ConversationMapper conversationMapper;
    private final HttpMemoryAgentClient memoryAgentClient;
    private final AppProperties properties;

    public ContextWindowService(MessageMapper messageMapper,
                                ConversationMapper conversationMapper,
                                HttpMemoryAgentClient memoryAgentClient,
                                AppProperties properties) {
        this.messageMapper = messageMapper;
        this.conversationMapper = conversationMapper;
        this.memoryAgentClient = memoryAgentClient;
        this.properties = properties;
    }

    /**
     * 组装本轮请求的上下文：读取会话消息、计算摘要与最近历史，摘要有变化时落库。
     */
    public Plan prepare(Conversation conversation, String excludeMessageId, String currentContent, Policy policy) {
        Policy effective = policy == null ? Policy.DEFAULT : policy;
        List<Message> rows = messageMapper.selectList(Wrappers.<Message>lambdaQuery()
                .eq(Message::getConversationId, conversation.getId())
                .orderByDesc(Message::getCreatedAt)
                .orderByDesc(Message::getId)
                .last("LIMIT " + WINDOW_LIMIT));

        List<Message> messages = new ArrayList<>(rows.size());
        for (Message row : rows) {
            if (excludeMessageId != null && excludeMessageId.equals(row.getId())) {
                continue;
            }
            messages.add(row);
        }
        // 查询按倒序取最近窗口，规划时统一为升序
        java.util.Collections.reverse(messages);

        Plan plan = buildPlan(messages, conversation.getSummary(), conversation.getSummaryWatermark(),
                currentContent, effective, remoteSummarizer(conversation, effective));
        if (plan.summarized()) {
            conversationMapper.update(null, Wrappers.<Conversation>lambdaUpdate()
                    .set(Conversation::getSummary, plan.summary())
                    .set(Conversation::getSummaryWatermark, plan.watermark())
                    .eq(Conversation::getId, conversation.getId()));
            conversation.setSummary(plan.summary());
            conversation.setSummaryWatermark(plan.watermark());
            log.info("上下文摘要已更新 conversationId={} 摘要消息数={} 历史条数={} 估算token={}",
                    conversation.getId(), plan.summarizedMessages(), plan.history().size(),
                    plan.estimatedTokens());
        }
        return plan;
    }

    /**
     * 纯计算入口：不访问数据库，便于单测覆盖摘要与截断边界。
     */
    public static Plan buildPlan(List<Message> messages,
                                 String existingSummary,
                                 String existingWatermark,
                                 String currentContent,
                                 Policy policy) {
        return buildPlan(messages, existingSummary, existingWatermark, currentContent, policy, null);
    }

    /**
     * 纯计算入口，{@code summarizer} 非空时优先使用智能面摘要，返回 null 或空摘要时回退本地拼接摘要。
     */
    static Plan buildPlan(List<Message> messages,
                          String existingSummary,
                          String existingWatermark,
                          String currentContent,
                          Policy policy,
                          Summarizer summarizer) {
        Policy effective = policy == null ? Policy.DEFAULT : policy;
        List<Message> valid = messages == null ? List.of() : messages.stream()
                .filter(message -> message != null && StringUtils.hasText(message.getContent()))
                .filter(message -> Message.ROLE_USER.equals(message.getRole())
                        || Message.ROLE_ASSISTANT.equals(message.getRole()))
                .filter(message -> !Message.STATUS_PENDING.equals(message.getStatus()))
                .toList();

        int keep = Math.max(2, effective.recentRounds() * 2);
        int recentStart = Math.max(0, valid.size() - keep);
        List<Message> older = valid.subList(0, recentStart);
        List<Message> recent = new ArrayList<>(valid.subList(recentStart, valid.size()));

        String summary = StringUtils.hasText(existingSummary) ? existingSummary.trim() : null;
        String watermark = existingWatermark;
        int summarizedMessages = 0;

        List<Message> uncovered = uncovered(older, existingWatermark);
        boolean overTrigger = !uncovered.isEmpty()
                && (estimateAll(valid) + TokenEstimator.estimate(currentContent) > effective.triggerTokens()
                || valid.size() > keep);
        if (overTrigger) {
            SummaryOutcome outcome = applySummarizer(summarizer, summary, uncovered);
            if (outcome == null) {
                summary = summarize(summary, uncovered, summaryMaxChars(effective));
                watermark = uncovered.get(uncovered.size() - 1).getId();
            } else {
                summary = outcome.summary();
                watermark = outcome.watermark();
            }
            summarizedMessages += uncovered.size();
        }

        int estimate = estimated(summary, recent, currentContent);
        // 摘要后仍超预算：把最早的一轮并入摘要，直到满足预算或只剩一轮
        while (estimate > effective.budgetTokens() && recent.size() > 2) {
            List<Message> dropped = new ArrayList<>(recent.subList(0, 2));
            SummaryOutcome outcome = applySummarizer(summarizer, summary, dropped);
            if (outcome == null) {
                summary = summarize(summary, dropped, summaryMaxChars(effective));
                watermark = dropped.get(1).getId();
            } else {
                summary = outcome.summary();
                watermark = outcome.watermark();
            }
            summarizedMessages += dropped.size();
            recent = new ArrayList<>(recent.subList(2, recent.size()));
            estimate = estimated(summary, recent, currentContent);
        }

        List<HistoryMessage> history = recent.stream()
                .map(message -> new HistoryMessage(message.getRole(), message.getContent()))
                .toList();
        boolean summarized = summarizedMessages > 0;
        return new Plan(summary, watermark, history, estimate, summarized, summarizedMessages);
    }

    /**
     * 水位之前的消息已被上一次摘要覆盖，这里只返回水位之后、仍未被摘要的旧消息。
     */
    private static List<Message> uncovered(List<Message> older, String watermark) {
        if (!StringUtils.hasText(watermark)) {
            return older;
        }
        int index = -1;
        for (int i = 0; i < older.size(); i++) {
            if (watermark.equals(older.get(i).getId())) {
                index = i;
                break;
            }
        }
        return index < 0 ? older : older.subList(index + 1, older.size());
    }

    /**
     * 智能面摘要器，返回 null 表示本次摘要失败，由规划流程回退本地拼接摘要。
     */
    @FunctionalInterface
    interface Summarizer {
        SummaryOutcome summarize(String base, List<Message> messages);
    }

    /**
     * @param summary   摘要文本
     * @param watermark 本次摘要覆盖的最后一条消息 ID
     */
    record SummaryOutcome(String summary, String watermark) {
    }

    /**
     * 构造 I-08 摘要器：仅在 Mock 关闭且显式开启摘要开关时生效，其余情况沿用本地摘要。
     */
    private Summarizer remoteSummarizer(Conversation conversation, Policy policy) {
        AppProperties.Agent agent = properties == null ? null : properties.agent();
        AppProperties.Agent.Context context = agent == null ? null : agent.context();
        if (memoryAgentClient == null || context == null || agent.mockEnabled() || !context.summaryEnabled()) {
            return null;
        }
        String userId = conversation.getUserId();
        String conversationId = conversation.getId();
        int maxTokens = policy.summaryMaxTokens();
        return (base, messages) -> {
            String from = messages.get(0).getId();
            String to = messages.get(messages.size() - 1).getId();
            HttpMemoryAgentClient.SummaryResult result = memoryAgentClient.summarize(
                    userId, conversationId, from, to, base, maxTokens);
            if (!result.success() || !StringUtils.hasText(result.summary())) {
                log.warn("智能面摘要不可用，回退本地摘要 conversationId={} errorCode={}",
                        conversationId, result.errorCode());
                return null;
            }
            return new SummaryOutcome(result.summary().trim(), result.coversUpToMessageId());
        };
    }

    private static SummaryOutcome applySummarizer(Summarizer summarizer, String base, List<Message> messages) {
        if (summarizer == null || messages.isEmpty()) {
            return null;
        }
        SummaryOutcome outcome = summarizer.summarize(base, messages);
        if (outcome == null || !StringUtils.hasText(outcome.summary())) {
            return null;
        }
        String last = messages.get(messages.size() - 1).getId();
        String watermark = coveredWithin(outcome.watermark(), messages) ? outcome.watermark() : last;
        return new SummaryOutcome(outcome.summary(), watermark);
    }

    /** 智能面返回的水位必须落在本次摘要区间内，避免异常响应把水位写回更早的位置 */
    private static boolean coveredWithin(String watermark, List<Message> messages) {
        if (!StringUtils.hasText(watermark)) {
            return false;
        }
        for (Message message : messages) {
            if (watermark.equals(message.getId())) {
                return true;
            }
        }
        return false;
    }

    private static int estimateAll(List<Message> messages) {
        int total = 0;
        for (Message message : messages) {
            total += TokenEstimator.estimate(message.getContent());
        }
        return total;
    }

    private static int estimated(String summary, List<Message> recent, String currentContent) {
        return TokenEstimator.estimate(summary) + estimateAll(recent) + TokenEstimator.estimate(currentContent);
    }

    private static int summaryMaxChars(Policy policy) {
        return Math.max(200, policy.summaryMaxTokens() * 2);
    }

    /**
     * 本地增量摘要：把新增的旧消息压成「用户：… / 助手：…」序列，超出上限时保留最近部分。
     */
    private static String summarize(String base, List<Message> messages, int maxChars) {
        StringBuilder builder = new StringBuilder(StringUtils.hasText(base) ? base.trim() : "");
        for (Message message : messages) {
            String line = (Message.ROLE_USER.equals(message.getRole()) ? "用户：" : "助手：")
                    + flatten(message.getContent());
            if (builder.length() > 0) {
                builder.append('；');
            }
            builder.append(line);
        }
        String text = builder.toString();
        if (text.length() <= maxChars) {
            return text;
        }
        return "…" + text.substring(text.length() - maxChars);
    }

    private static String flatten(String content) {
        String flat = content.replaceAll("\\s+", " ").trim();
        return flat.length() <= LINE_MAX ? flat : flat.substring(0, LINE_MAX) + "…";
    }
}
