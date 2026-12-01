package com.agenthub.tool.service;

import com.agenthub.tool.entity.McpServer;
import com.agenthub.tool.entity.ToolCallLog;
import com.agenthub.tool.mapper.McpServerMapper;
import com.agenthub.tool.mapper.ToolCallLogMapper;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 工具调用审计的服务标识归一：Python 智能面回传服务 ID，Mock 流回传 slug。
 */
class ToolCallLogServiceTest {

    private final ToolCallLogMapper callLogMapper = mock(ToolCallLogMapper.class);
    private final McpServerMapper serverMapper = mock(McpServerMapper.class);
    private final ToolCallLogService service = new ToolCallLogService(callLogMapper, serverMapper);

    @Test
    void resolvesServerIdWhenUpstreamSendsId() {
        when(serverMapper.selectOne(any())).thenReturn(server("s-weather", "weather"));

        service.record(record("01M62NZS0MAHAN33GQXGTWFGV8"));

        assertThat(captured().getServerId()).isEqualTo("s-weather");
    }

    @Test
    void keepsServerIdWhenUpstreamSendsSlug() {
        when(serverMapper.selectOne(any())).thenReturn(server("s-weather", "weather"));

        service.record(record("weather"));

        assertThat(captured().getServerId()).isEqualTo("s-weather");
    }

    @Test
    void fallsBackToUnknownWhenServerNotFound() {
        when(serverMapper.selectOne(any())).thenReturn(null);

        service.record(record("missing"));

        assertThat(captured().getServerId()).isEqualTo("unknown");
    }

    private ToolCallLog captured() {
        ArgumentCaptor<ToolCallLog> captor = ArgumentCaptor.forClass(ToolCallLog.class);
        verify(callLogMapper).insert(captor.capture());
        return captor.getValue();
    }

    private static ToolCallLogService.Record record(String serverRef) {
        return new ToolCallLogService.Record(
                "trace-1", "user-1", "conv-1", "msg-a-1", serverRef,
                "weather.get_weather", "call-1", "{}", "北京晴", "success", 12, null);
    }

    private static McpServer server(String id, String slug) {
        McpServer server = new McpServer();
        server.setId(id);
        server.setSlug(slug);
        return server;
    }
}
