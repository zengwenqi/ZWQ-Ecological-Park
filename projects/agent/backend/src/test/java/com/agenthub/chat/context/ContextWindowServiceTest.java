package com.agenthub.chat.context;

import com.agenthub.config.AppProperties;
import com.agenthub.conversation.entity.Conversation;
import com.agenthub.conversation.entity.Message;
import com.agenthub.conversation.mapper.ConversationMapper;
import com.agenthub.conversation.mapper.MessageMapper;
import com.agenthub.memory.agent.HttpMemoryAgentClient;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * 上下文预算与摘要压缩的纯计算测试，覆盖 05 §15.3 的触发、水位与截断规则。
 */
class ContextWindowServiceTest {

    private static final ContextWindowService.Policy POLICY =
            new ContextWindowService.Policy(8000, 6, 2800, 500);

    @BeforeAll
    static void initTableInfo() {
        MapperBuilderAssistant assistant = new MapperBuilderAssistant(new MybatisConfiguration(), "");
        TableInfoHelper.initTableInfo(assistant, Conversation.class);
    }

    @Test
    void summarizesRoundsBeyondRecentWindow() {
        List<Message> messages = rounds(8, "第%d轮的问题", "第%d轮的回答");

        ContextWindowService.Plan plan = ContextWindowService.buildPlan(messages, null, null, "本轮新问题", POLICY);

        assertThat(plan.summarized()).isTrue();
        assertThat(plan.history()).hasSize(12);
        assertThat(plan.history().get(0).content()).isEqualTo("第3轮的问题");
        assertThat(plan.summary()).contains("第1轮的问题").contains("第2轮的回答");
        assertThat(plan.watermark()).isEqualTo(messages.get(3).getId());
    }

    @Test
    void keepsRecentRoundsWhenConversationIsShort() {
        List<Message> messages = rounds(3, "问题%d", "回答%d");

        ContextWindowService.Plan plan = ContextWindowService.buildPlan(messages, null, null, "本轮", POLICY);

        assertThat(plan.summarized()).isFalse();
        assertThat(plan.summary()).isNull();
        assertThat(plan.watermark()).isNull();
        assertThat(plan.history()).hasSize(6);
    }

    @Test
    void doesNotResummarizeMessagesBeforeWatermark() {
        List<Message> messages = rounds(7, "问题%d", "回答%d");

        ContextWindowService.Plan plan = ContextWindowService.buildPlan(
                messages, "既有摘要", messages.get(1).getId(), "本轮", POLICY);

        assertThat(plan.summarized()).isFalse();
        assertThat(plan.summary()).isEqualTo("既有摘要");
        assertThat(plan.watermark()).isEqualTo(messages.get(1).getId());
        assertThat(plan.history()).hasSize(12);
    }

    @Test
    void trimsHistoryWhenSummaryStillExceedsBudget() {
        String longText = "很长的上下文内容".repeat(250);
        List<Message> messages = rounds(10, longText, longText);
        ContextWindowService.Policy tight = new ContextWindowService.Policy(4000, 6, 1000, 500);

        ContextWindowService.Plan plan = ContextWindowService.buildPlan(messages, null, null, "本轮问题", tight);

        assertThat(plan.summarized()).isTrue();
        assertThat(plan.history().size()).isLessThan(12).isGreaterThanOrEqualTo(2);
        assertThat(plan.estimatedTokens()).isLessThanOrEqualTo(tight.budgetTokens());
    }

    @Test
    void ignoresPendingAndEmptyMessages() {
        List<Message> messages = new ArrayList<>(rounds(2, "问题%d", "回答%d"));
        Message pending = message(Message.ROLE_ASSISTANT, "", Message.STATUS_PENDING, "pending-1");
        Message blank = message(Message.ROLE_USER, "   ", Message.STATUS_COMPLETED, "blank-1");
        messages.add(pending);
        messages.add(blank);

        ContextWindowService.Plan plan = ContextWindowService.buildPlan(messages, null, null, "本轮", POLICY);

        assertThat(plan.history()).hasSize(4);
    }

    @Test
    void usesRemoteSummaryAndCoveredWatermark() {
        List<Message> messages = rounds(8, "问题%d", "回答%d");
        List<String> captured = new ArrayList<>();

        ContextWindowService.Plan plan = ContextWindowService.buildPlan(messages, null, null, "本轮", POLICY,
                (base, covered) -> {
                    captured.add(covered.get(0).getId() + "~" + covered.get(covered.size() - 1).getId());
                    return new ContextWindowService.SummaryOutcome("智能面摘要", covered.get(covered.size() - 1).getId());
                });

        assertThat(plan.summarized()).isTrue();
        assertThat(plan.summary()).isEqualTo("智能面摘要");
        assertThat(plan.watermark()).isEqualTo(messages.get(3).getId());
        assertThat(captured).containsExactly("u1~a2");
    }

    @Test
    void fallsBackToLocalSummaryWhenRemoteReturnsNull() {
        List<Message> messages = rounds(8, "第%d轮的问题", "第%d轮的回答");

        ContextWindowService.Plan plan = ContextWindowService.buildPlan(messages, null, null, "本轮", POLICY,
                (base, covered) -> null);

        assertThat(plan.summarized()).isTrue();
        assertThat(plan.summary()).contains("用户：第1轮的问题");
        assertThat(plan.watermark()).isEqualTo(messages.get(3).getId());
    }

    @Test
    void ignoresRemoteWatermarkOutsideCoveredRange() {
        List<Message> messages = rounds(8, "问题%d", "回答%d");

        ContextWindowService.Plan plan = ContextWindowService.buildPlan(messages, null, null, "本轮", POLICY,
                (base, covered) -> new ContextWindowService.SummaryOutcome("智能面摘要", "not-in-range"));

        assertThat(plan.summary()).isEqualTo("智能面摘要");
        assertThat(plan.watermark()).isEqualTo(messages.get(3).getId());
    }

    @Test
    void prepare_skipsRemoteSummaryInMockMode() {
        List<Message> messages = rounds(8, "问题%d", "回答%d");
        MessageMapper messageMapper = mock(MessageMapper.class);
        when(messageMapper.selectList(any())).thenReturn(descending(messages));
        HttpMemoryAgentClient client = mock(HttpMemoryAgentClient.class);
        ContextWindowService service = new ContextWindowService(messageMapper,
                mock(ConversationMapper.class), client, properties(true, true));

        ContextWindowService.Plan plan = service.prepare(conversation(), null, "本轮", POLICY);

        assertThat(plan.summarized()).isTrue();
        assertThat(plan.summary()).contains("用户：问题1");
        verifyNoInteractions(client);
    }

    @Test
    void prepare_usesRemoteSummaryWhenEnabled() {
        List<Message> messages = rounds(8, "问题%d", "回答%d");
        MessageMapper messageMapper = mock(MessageMapper.class);
        when(messageMapper.selectList(any())).thenReturn(descending(messages));
        HttpMemoryAgentClient client = mock(HttpMemoryAgentClient.class);
        when(client.summarize(eq("u-1"), eq("c-1"), eq("u1"), eq("a2"), any(), anyInt()))
                .thenReturn(new HttpMemoryAgentClient.SummaryResult(
                        true, "智能面摘要", 120, 30, "a2", "deepseek-chat", false, null));
        ContextWindowService service = new ContextWindowService(messageMapper,
                mock(ConversationMapper.class), client, properties(false, true));

        ContextWindowService.Plan plan = service.prepare(conversation(), null, "本轮", POLICY);

        assertThat(plan.summary()).isEqualTo("智能面摘要");
        assertThat(plan.watermark()).isEqualTo("a2");
        verify(client).summarize(eq("u-1"), eq("c-1"), eq("u1"), eq("a2"), any(), anyInt());
    }

    private static Conversation conversation() {
        Conversation conversation = new Conversation();
        conversation.setId("c-1");
        conversation.setUserId("u-1");
        return conversation;
    }

    private static AppProperties properties(boolean mockEnabled, boolean summaryEnabled) {
        AppProperties properties = mock(AppProperties.class);
        AppProperties.Agent agent = mock(AppProperties.Agent.class);
        AppProperties.Agent.Context context = mock(AppProperties.Agent.Context.class);
        when(properties.agent()).thenReturn(agent);
        when(agent.mockEnabled()).thenReturn(mockEnabled);
        when(agent.context()).thenReturn(context);
        when(context.summaryEnabled()).thenReturn(summaryEnabled);
        return properties;
    }

    private static List<Message> descending(List<Message> messages) {
        List<Message> rows = new ArrayList<>(messages);
        Collections.reverse(rows);
        return rows;
    }

    private static List<Message> rounds(int count, String userFormat, String assistantFormat) {
        List<Message> messages = new ArrayList<>(count * 2);
        for (int i = 1; i <= count; i++) {
            String userText = userFormat.contains("%d") ? String.format(userFormat, i) : userFormat;
            String assistantText = assistantFormat.contains("%d") ? String.format(assistantFormat, i) : assistantFormat;
            messages.add(message(Message.ROLE_USER, userText, Message.STATUS_COMPLETED, "u" + i));
            messages.add(message(Message.ROLE_ASSISTANT, assistantText, Message.STATUS_COMPLETED, "a" + i));
        }
        return messages;
    }

    private static Message message(String role, String content, String status, String id) {
        Message message = new Message();
        message.setId(id);
        message.setRole(role);
        message.setContent(content);
        message.setStatus(status);
        return message;
    }
}
