package com.agenthub.memory.service;

import com.agenthub.common.error.BusinessException;
import com.agenthub.common.error.ErrorCode;
import com.agenthub.config.AppProperties;
import com.agenthub.conversation.mapper.MessageMapper;
import com.agenthub.memory.agent.HttpMemoryAgentClient;
import com.agenthub.memory.entity.MemoryItem;
import com.agenthub.memory.mapper.MemoryItemMapper;
import com.agenthub.memory.vo.MemoryClearVO;
import com.agenthub.user.entity.User;
import com.agenthub.user.mapper.UserMapper;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * I-10/I-11 记忆删除与清空接入：远端物理删除、错误码映射、开关关闭回退软删除（05 §13.5）。
 */
class MemoryServiceManageTest {

    static {
        TableInfoHelper.initTableInfo(new MapperBuilderAssistant(new MybatisConfiguration(), ""), MemoryItem.class);
    }

    private final MemoryItemMapper memoryItemMapper = mock(MemoryItemMapper.class);
    private final UserMapper userMapper = mock(UserMapper.class);
    private final MessageMapper messageMapper = mock(MessageMapper.class);
    private final HttpMemoryAgentClient memoryAgentClient = mock(HttpMemoryAgentClient.class);
    private final AppProperties properties = mock(AppProperties.class);
    private final AppProperties.Agent agent = mock(AppProperties.Agent.class);

    private MemoryService service;

    @BeforeEach
    void setUp() {
        when(properties.agent()).thenReturn(agent);
        when(agent.mockEnabled()).thenReturn(false);
        when(agent.memory()).thenReturn(new AppProperties.Agent.Memory(false, Duration.ofSeconds(30), true));
        when(userMapper.selectById("u-1")).thenReturn(user());
        service = new MemoryService(memoryItemMapper, userMapper, messageMapper, memoryAgentClient, properties);
    }

    @Test
    void deleteRemoteSuccessSkipsLocalSoftDelete() {
        when(memoryItemMapper.selectById("mem-1")).thenReturn(item("mem-1", "u-1"));
        when(memoryAgentClient.deleteItem("u-1", "mem-1"))
                .thenReturn(new HttpMemoryAgentClient.ManageResult(true, 1, null));

        service.delete("u-1", "mem-1");

        verify(memoryAgentClient).deleteItem("u-1", "mem-1");
        verify(memoryItemMapper, never()).updateById(any(MemoryItem.class));
    }

    @Test
    void deleteRemoteNotFoundMapsTo50003() {
        when(memoryItemMapper.selectById("mem-1")).thenReturn(item("mem-1", "u-1"));
        when(memoryAgentClient.deleteItem("u-1", "mem-1"))
                .thenReturn(new HttpMemoryAgentClient.ManageResult(false, 0, "50003"));

        assertThatThrownBy(() -> service.delete("u-1", "mem-1"))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getErrorCode())
                .isEqualTo(ErrorCode.MEMORY_NOT_FOUND);
        verify(memoryItemMapper, never()).updateById(any(MemoryItem.class));
    }

    @Test
    void deleteRemoteFailureMapsTo50002() {
        when(memoryItemMapper.selectById("mem-1")).thenReturn(item("mem-1", "u-1"));
        when(memoryAgentClient.deleteItem("u-1", "mem-1"))
                .thenReturn(new HttpMemoryAgentClient.ManageResult(false, 0, "50006"));

        assertThatThrownBy(() -> service.delete("u-1", "mem-1"))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getErrorCode())
                .isEqualTo(ErrorCode.MEMORY_WRITE_FAILED);
    }

    @Test
    void deleteRejectsForeignItemBeforeRemoteCall() {
        when(memoryItemMapper.selectById("mem-1")).thenReturn(item("mem-1", "u-2"));

        assertThatThrownBy(() -> service.delete("u-1", "mem-1"))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getErrorCode())
                .isEqualTo(ErrorCode.MEMORY_NOT_FOUND);
        verify(memoryAgentClient, never()).deleteItem(any(), any());
    }

    @Test
    void deleteWithManageDisabledKeepsLocalSoftDelete() {
        when(agent.memory()).thenReturn(new AppProperties.Agent.Memory(false, Duration.ofSeconds(30), false));
        when(memoryItemMapper.selectById("mem-1")).thenReturn(item("mem-1", "u-1"));

        service.delete("u-1", "mem-1");

        verify(memoryAgentClient, never()).deleteItem(any(), any());
        verify(memoryItemMapper).updateById(any(MemoryItem.class));
    }

    @Test
    void clearRemoteReturnsDeletedCountWithoutLocalUpdate() {
        when(memoryAgentClient.clearItems("u-1"))
                .thenReturn(new HttpMemoryAgentClient.ManageResult(true, 2, null));

        MemoryClearVO result = service.clear("u-1");

        assertThat(result.deletedCount()).isEqualTo(2);
        verify(memoryItemMapper, never()).update(any(), any());
    }

    @Test
    void clearRemoteFailureMapsTo50002() {
        when(memoryAgentClient.clearItems("u-1"))
                .thenReturn(new HttpMemoryAgentClient.ManageResult(false, 0, "50006"));

        assertThatThrownBy(() -> service.clear("u-1"))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getErrorCode())
                .isEqualTo(ErrorCode.MEMORY_WRITE_FAILED);
    }

    @Test
    void clearWithManageDisabledKeepsLocalSoftDelete() {
        when(agent.memory()).thenReturn(new AppProperties.Agent.Memory(false, Duration.ofSeconds(30), false));
        when(memoryItemMapper.selectCount(any())).thenReturn(3L);

        MemoryClearVO result = service.clear("u-1");

        assertThat(result.deletedCount()).isEqualTo(3);
        verify(memoryAgentClient, never()).clearItems(any());
        verify(memoryItemMapper).update(any(), any());
    }

    private static User user() {
        User user = new User();
        user.setId("u-1");
        user.setMemoryEnabled(true);
        return user;
    }

    private static MemoryItem item(String id, String userId) {
        MemoryItem item = new MemoryItem();
        item.setId(id);
        item.setUserId(userId);
        item.setStatus(MemoryItem.STATUS_ACTIVE);
        return item;
    }
}
