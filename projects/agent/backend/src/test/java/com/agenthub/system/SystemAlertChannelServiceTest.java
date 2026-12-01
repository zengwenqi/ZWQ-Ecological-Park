package com.agenthub.system;

import com.agenthub.common.error.BusinessException;
import com.agenthub.system.dto.SaveAlertChannelRequest;
import com.agenthub.system.entity.SystemAlertChannel;
import com.agenthub.system.mapper.SystemAlertChannelMapper;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

/**
 * 告警通道校验、级别分流与空通道兜底用例，契约见 05 §12.27。
 */
class SystemAlertChannelServiceTest {

    private final SystemAlertChannelMapper mapper = mock(SystemAlertChannelMapper.class);
    private final SystemAlertChannelService service = new SystemAlertChannelService(mapper);

    @BeforeAll
    static void initTableInfo() {
        MapperBuilderAssistant assistant = new MapperBuilderAssistant(new MybatisConfiguration(), "");
        TableInfoHelper.initTableInfo(assistant, SystemAlertChannel.class);
    }

    @Test
    void createShouldRejectNonHttpUrl() {
        BusinessException ex = assertThrows(BusinessException.class, () -> service.create(
                new SaveAlertChannelRequest("钉钉", "ftp://example.com/hook", "warning", null, null, null, true)));

        assertEquals(400, ex.getErrorCode().getCode());
    }

    @Test
    void createShouldRejectUnknownLevel() {
        BusinessException ex = assertThrows(BusinessException.class, () -> service.create(
                new SaveAlertChannelRequest("钉钉", "https://example.com/hook", "critical", null, null, null, true)));

        assertEquals(400, ex.getErrorCode().getCode());
    }

    @Test
    void dispatchShouldSkipChannelWithHigherMinLevel() {
        SystemAlertChannel channel = new SystemAlertChannel();
        channel.setId("c1");
        channel.setName("仅错误");
        channel.setWebhookUrl("http://127.0.0.1:1/hook");
        channel.setMinLevel("error");
        channel.setEnabled(1);
        doReturn(List.of(channel)).when(mapper).selectList(any());

        service.dispatch("测试告警", "info");

        // 级别不足被过滤，不发起投递也不更新发送状态
        verify(mapper, never()).updateById(any(SystemAlertChannel.class));
    }

    @Test
    void dispatchShouldSkipChannelWhenKeywordNotMatched() {
        SystemAlertChannel channel = new SystemAlertChannel();
        channel.setId("c2");
        channel.setName("数据库专用");
        channel.setWebhookUrl("http://127.0.0.1:1/hook");
        channel.setMinLevel("warning");
        channel.setKeyword("数据库,MySQL");
        channel.setEnabled(1);
        doReturn(List.of(channel)).when(mapper).selectList(any());

        service.dispatch("Redis 连接失败", "error");

        verify(mapper, never()).updateById(any(SystemAlertChannel.class));
    }

    @Test
    void dispatchShouldSkipChannelDuringChannelQuietHours() {
        java.time.LocalTime now = java.time.LocalTime.now(java.time.ZoneOffset.ofHours(8));
        SystemAlertChannel channel = new SystemAlertChannel();
        channel.setId("c3");
        channel.setName("夜间静默");
        channel.setWebhookUrl("http://127.0.0.1:1/hook");
        channel.setMinLevel("warning");
        channel.setQuietStart(now.minusHours(1).toString().substring(0, 5));
        channel.setQuietEnd(now.plusHours(1).toString().substring(0, 5));
        channel.setEnabled(1);
        doReturn(List.of(channel)).when(mapper).selectList(any());

        service.dispatch("数据库连接异常", "error");

        verify(mapper, never()).updateById(any(SystemAlertChannel.class));
    }

    @Test
    void createShouldRejectUnpairedQuietWindow() {
        BusinessException ex = assertThrows(BusinessException.class, () -> service.create(
                new SaveAlertChannelRequest("钉钉", "https://example.com/hook", "warning",
                        null, "23:00", null, true)));

        assertEquals(400, ex.getErrorCode().getCode());
    }

    @Test
    void testAllShouldRejectWhenNoEnabledChannel() {
        doReturn(List.of()).when(mapper).selectList(any());

        BusinessException ex = assertThrows(BusinessException.class, () -> service.testAll());

        assertEquals(400, ex.getErrorCode().getCode());
    }
}
