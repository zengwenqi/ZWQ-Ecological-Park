package com.agenthub.memory.service;

import com.agenthub.config.AppProperties;
import com.agenthub.conversation.entity.Message;
import com.agenthub.conversation.mapper.MessageMapper;
import com.agenthub.memory.agent.HttpMemoryAgentClient;
import com.agenthub.memory.entity.MemoryItem;
import com.agenthub.memory.mapper.MemoryItemMapper;
import com.agenthub.user.entity.User;
import com.agenthub.user.mapper.UserMapper;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.List;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyDouble;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * I-09 记忆抽取接入：触发时机、成功跳过本地落库、失败回退本地规则（04 §8.3、05 §13.5）。
 */
class MemoryServiceExtractTest {

    static {
        MapperBuilderAssistant assistant = new MapperBuilderAssistant(new MybatisConfiguration(), "");
        TableInfoHelper.initTableInfo(assistant, Message.class);
        TableInfoHelper.initTableInfo(assistant, MemoryItem.class);
    }

    private final MemoryItemMapper memoryItemMapper = mock(MemoryItemMapper.class);
    private final UserMapper userMapper = mock(UserMapper.class);
    private final MessageMapper messageMapper = mock(MessageMapper.class);
    private final HttpMemoryAgentClient memoryAgentClient = mock(HttpMemoryAgentClient.class);
    private final AppProperties properties = mock(AppProperties.class);

    private MemoryService service;

    @BeforeEach
    void setUp() {
        AppProperties.Agent agent = mock(AppProperties.Agent.class);
        when(properties.agent()).thenReturn(agent);
        when(agent.mockEnabled()).thenReturn(false);
        when(agent.memory()).thenReturn(new AppProperties.Agent.Memory(true, Duration.ofSeconds(30), false));
        service = new MemoryService(memoryItemMapper, userMapper, messageMapper, memoryAgentClient, properties);
    }

    @Test
    void sixthRoundUsesRemoteExtractionWithoutLocalInsert() {
        when(userMapper.selectById("u-1")).thenReturn(user(true));
        when(messageMapper.selectCount(any())).thenReturn(6L);
        when(messageMapper.selectList(any())).thenReturn(List.of(message("m-2"), message("m-1")));
        when(memoryAgentClient.extract(eq("u-1"), eq("c-1"), eq(List.of("m-1", "m-2")), anyDouble()))
                .thenReturn(new HttpMemoryAgentClient.ExtractResult(true, 1, 0, 0, List.of(), null));

        service.capture("u-1", "c-1", "m-2", "我的名字是张三，回答请简洁");

        verify(memoryAgentClient).extract("u-1", "c-1", List.of("m-1", "m-2"), 0.60D);
        verify(memoryItemMapper, never()).insert(any(MemoryItem.class));
    }

    @Test
    void remoteFailureFallsBackToLocalExtraction() {
        when(userMapper.selectById("u-1")).thenReturn(user(true));
        when(messageMapper.selectCount(any())).thenReturn(6L);
        when(messageMapper.selectList(any())).thenReturn(List.of(message("m-1")));
        when(memoryAgentClient.extract(any(), any(), any(), anyDouble()))
                .thenReturn(new HttpMemoryAgentClient.ExtractResult(false, 0, 0, 0, List.of(), "50006"));
        when(memoryItemMapper.selectCount(any())).thenReturn(0L);

        service.capture("u-1", "c-1", "m-1", "我的名字是张三");

        verify(memoryItemMapper).insert(any(MemoryItem.class));
    }

    @Test
    void nonSixthRoundKeepsLocalExtraction() {
        when(userMapper.selectById("u-1")).thenReturn(user(true));
        when(messageMapper.selectCount(any())).thenReturn(5L);
        when(memoryItemMapper.selectCount(any())).thenReturn(0L);

        service.capture("u-1", "c-1", "m-1", "我的名字是张三");

        verify(memoryAgentClient, never()).extract(any(), any(), any(), anyDouble());
        verify(memoryItemMapper).insert(any(MemoryItem.class));
    }

    @Test
    void disabledSwitchKeepsLocalExtraction() {
        AppProperties.Agent agent = properties.agent();
        when(agent.memory()).thenReturn(new AppProperties.Agent.Memory(false, Duration.ofSeconds(30), false));
        when(userMapper.selectById("u-1")).thenReturn(user(true));
        when(messageMapper.selectCount(any())).thenReturn(6L);
        when(memoryItemMapper.selectCount(any())).thenReturn(0L);

        service.capture("u-1", "c-1", "m-1", "我的名字是张三");

        verify(memoryAgentClient, never()).extract(any(), any(), any(), anyDouble());
        verify(memoryItemMapper).insert(any(MemoryItem.class));
    }

    @Test
    void memoryDisabledSkipsExtraction() {
        when(userMapper.selectById("u-1")).thenReturn(user(false));

        service.capture("u-1", "c-1", "m-1", "我的名字是张三");

        verify(memoryAgentClient, never()).extract(any(), any(), any(), anyDouble());
        verify(memoryItemMapper, never()).insert(any(MemoryItem.class));
    }

    private static User user(boolean memoryEnabled) {
        User user = new User();
        user.setId("u-1");
        user.setMemoryEnabled(memoryEnabled);
        return user;
    }

    private static Message message(String id) {
        Message message = new Message();
        message.setId(id);
        message.setRole(Message.ROLE_USER);
        return message;
    }
}
