package com.agenthub.tool.service;

import com.agenthub.auth.security.AuthPrincipal;
import com.agenthub.common.error.BusinessException;
import com.agenthub.common.error.ErrorCode;
import com.agenthub.tool.agent.HttpMcpAgentClient;
import com.agenthub.tool.dto.ToolTestRequest;
import com.agenthub.tool.entity.McpServer;
import com.agenthub.tool.entity.ToolCallLog;
import com.agenthub.tool.entity.ToolDefinition;
import com.agenthub.tool.mapper.McpServerMapper;
import com.agenthub.tool.mapper.ToolCallLogMapper;
import com.agenthub.tool.mapper.ToolPermissionMapper;
import com.agenthub.tool.vo.ToolTestVO;
import com.agenthub.user.mapper.RoleMapper;
import com.agenthub.user.mapper.UserMapper;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 工具试用在真实模式下走 I-14，并把结果与错误码写入 tool_call_log（05 §13.6）。
 */
class ToolCatalogServiceMcpTest {

    private final McpServerMapper serverMapper = mock(McpServerMapper.class);
    private final ToolPermissionMapper permissionMapper = mock(ToolPermissionMapper.class);
    private final ToolCallLogMapper callLogMapper = mock(ToolCallLogMapper.class);
    private final UserMapper userMapper = mock(UserMapper.class);
    private final RoleMapper roleMapper = mock(RoleMapper.class);
    private final McpServerService serverService = mock(McpServerService.class);
    private final ToolAccessService accessService = mock(ToolAccessService.class);
    private final AuditLogService auditLogService = mock(AuditLogService.class);
    private final HttpMcpAgentClient mcpAgentClient = mock(HttpMcpAgentClient.class);

    private final ToolCatalogService service = new ToolCatalogService(serverMapper, permissionMapper,
            callLogMapper, userMapper, roleMapper, serverService, accessService, auditLogService,
            new ObjectMapper(), mcpAgentClient);

    private final AuthPrincipal principal =
            new AuthPrincipal("u-1", "admin", "admin", "jti", Instant.now(), "session-1", "web");

    @BeforeEach
    void setUp() {
        McpServer server = server();
        when(serverMapper.selectOne(any())).thenReturn(server);
        when(serverService.mockMode()).thenReturn(false);
        when(serverService.catalogOf(server)).thenReturn(List.of(
                new ToolDefinition("get_weather", "查询天气",
                        Map.of("type", "object", "required", List.of("city")))));
        when(accessService.isAuthorized("u-1", "admin", "srv-1", "weather.get_weather"))
                .thenReturn(true);
    }

    @Test
    void calls_agent_and_records_successful_call_log() {
        when(mcpAgentClient.callTool(eq("srv-1"), eq("weather.get_weather"), eq("u-1"),
                any(), any(), eq(10000)))
                .thenReturn(new HttpMcpAgentClient.CallResult(ToolCallLog.STATUS_SUCCESS,
                        Map.of("city", "北京", "weather", "晴"), "北京 晴", 320L, false, null, ""));

        ToolTestVO vo = service.test(principal, "weather.get_weather",
                new ToolTestRequest(Map.of("city", "北京")));

        assertThat(vo.status()).isEqualTo(ToolCallLog.STATUS_SUCCESS);
        assertThat(vo.result()).containsEntry("city", "北京");
        assertThat(vo.durationMs()).isEqualTo(320L);
        ToolCallLog log = captureLog();
        assertThat(log.getStatus()).isEqualTo(ToolCallLog.STATUS_SUCCESS);
        assertThat(log.getErrorCode()).isNull();
        assertThat(log.getToolName()).isEqualTo("weather.get_weather");
        assertThat(log.getResultDigest()).isEqualTo("北京 晴");
    }

    @Test
    void records_failed_call_log_then_throws_mapped_error() {
        when(mcpAgentClient.callTool(any(), any(), any(), any(), any(), any()))
                .thenReturn(new HttpMcpAgentClient.CallResult(ToolCallLog.STATUS_FAILED,
                        null, "工具不存在: weather.get_weather", 12L, false, "40006", "工具不存在"));

        assertThatThrownBy(() -> service.test(principal, "weather.get_weather",
                new ToolTestRequest(Map.of("city", "北京"))))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getErrorCode())
                .isEqualTo(ErrorCode.TOOL_NOT_FOUND);
        ToolCallLog log = captureLog();
        assertThat(log.getStatus()).isEqualTo(ToolCallLog.STATUS_FAILED);
        assertThat(log.getErrorCode()).isEqualTo("40006");
    }

    @Test
    void timeout_status_is_recorded_as_timeout() {
        when(mcpAgentClient.callTool(any(), any(), any(), any(), any(), any()))
                .thenReturn(new HttpMcpAgentClient.CallResult(ToolCallLog.STATUS_TIMEOUT,
                        null, "工具调用超时", 10000L, false, "40001", "工具调用超时"));

        assertThatThrownBy(() -> service.test(principal, "weather.get_weather",
                new ToolTestRequest(Map.of("city", "北京"))))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getErrorCode())
                .isEqualTo(ErrorCode.TOOL_TIMEOUT);
        assertThat(captureLog().getStatus()).isEqualTo(ToolCallLog.STATUS_TIMEOUT);
    }

    private ToolCallLog captureLog() {
        ArgumentCaptor<ToolCallLog> captor = ArgumentCaptor.forClass(ToolCallLog.class);
        verify(callLogMapper).insert(captor.capture());
        return captor.getValue();
    }

    private static McpServer server() {
        McpServer server = new McpServer();
        server.setId("srv-1");
        server.setName("天气服务");
        server.setSlug("weather");
        server.setTransport(McpServer.TRANSPORT_STDIO);
        server.setCommand("python");
        server.setEnabled(true);
        server.setTimeoutMs(10000);
        server.setHealthStatus(McpServer.HEALTHY);
        return server;
    }
}
