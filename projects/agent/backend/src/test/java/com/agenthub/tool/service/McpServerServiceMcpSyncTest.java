package com.agenthub.tool.service;

import com.agenthub.auth.security.AuthPrincipal;
import com.agenthub.common.crypto.RsaCipher;
import com.agenthub.common.error.BusinessException;
import com.agenthub.common.error.ErrorCode;
import com.agenthub.config.AppProperties;
import com.agenthub.tool.agent.HttpMcpAgentClient;
import com.agenthub.tool.dto.CreateMcpServerRequest;
import com.agenthub.tool.entity.McpServer;
import com.agenthub.tool.entity.ToolDefinition;
import com.agenthub.tool.mapper.McpServerMapper;
import com.agenthub.tool.mapper.ToolPermissionMapper;
import com.agenthub.tool.vo.ServerSyncVO;
import com.agenthub.tool.vo.ServerTestVO;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 真实模式下 MCP 注册/测试/同步以 Python I-13 结果为准（05 §13.6）。
 */
class McpServerServiceMcpSyncTest {

    private final McpServerMapper serverMapper = mock(McpServerMapper.class);
    private final ToolPermissionMapper permissionMapper = mock(ToolPermissionMapper.class);
    private final ToolAccessService accessService = mock(ToolAccessService.class);
    private final AuditLogService auditLogService = mock(AuditLogService.class);
    private final AppProperties properties = mock(AppProperties.class);
    private final AppProperties.Agent agent = mock(AppProperties.Agent.class);
    private final HttpMcpAgentClient mcpAgentClient = mock(HttpMcpAgentClient.class);
    private final RsaCipher rsaCipher = mock(RsaCipher.class);

    private final AuthPrincipal principal =
            new AuthPrincipal("u-1", "admin", "admin", "jti", Instant.now(), "session-1", "web");

    private final McpServerService service = new McpServerService(serverMapper, permissionMapper,
            accessService, auditLogService, properties, mcpAgentClient, rsaCipher);

    @BeforeEach
    void setUp() {
        when(properties.agent()).thenReturn(agent);
        when(agent.mockEnabled()).thenReturn(false);
        when(accessService.rules(eq("u-1"), eq("admin"), any()))
                .thenReturn(new ToolAccessService.Rules(List.of(), List.of()));
    }

    @Test
    void create_saves_server_then_syncs_tools_from_agent() {
        when(mcpAgentClient.syncServer(any())).thenReturn(syncResult(true, List.of(
                new ToolDefinition("get_weather", "查询天气",
                        Map.of("type", "object", "required", List.of("city"))))));

        service.create(principal, request());

        InOrder order = inOrder(serverMapper, mcpAgentClient);
        order.verify(serverMapper).insert(any(McpServer.class));
        order.verify(mcpAgentClient).syncServer(any());
        order.verify(serverMapper).updateById(any(McpServer.class));
        McpServer saved = captureUpdated();
        assertThat(saved.getHealthStatus()).isEqualTo(McpServer.HEALTHY);
        assertThat(service.catalogOf(saved)).hasSize(1);
        assertThat(service.catalogOf(saved).get(0).toolName()).isEqualTo("get_weather");
    }

    @Test
    void create_keeps_unhealthy_and_empty_tools_when_sync_fails() {
        when(mcpAgentClient.syncServer(any()))
                .thenReturn(new HttpMcpAgentClient.SyncResult(false, McpServer.UNHEALTHY,
                        List.of(), 3000L, 1761696000000L, "40005", "upstream unavailable"));

        service.create(principal, request());

        McpServer saved = captureUpdated();
        assertThat(saved.getHealthStatus()).isEqualTo(McpServer.UNHEALTHY);
        assertThat(service.catalogOf(saved)).isEmpty();
    }

    @Test
    void test_uses_sync_result_and_reports_error_code() {
        when(serverMapper.selectById("srv-1")).thenReturn(server());
        when(mcpAgentClient.syncServer("srv-1"))
                .thenReturn(new HttpMcpAgentClient.SyncResult(false, McpServer.UNHEALTHY,
                        List.of(), 3000L, 1761696000000L, "40001", "timeout"));

        ServerTestVO vo = service.test(principal, "srv-1");

        assertThat(vo.reachable()).isFalse();
        assertThat(vo.latencyMs()).isEqualTo(3000L);
        assertThat(vo.errorCode()).isEqualTo(ErrorCode.MCP_UNAVAILABLE.getCode());
        assertThat(vo.tools()).isEmpty();
        verify(serverMapper).updateById(any(McpServer.class));
    }

    @Test
    void test_returns_tools_when_agent_healthy() {
        when(serverMapper.selectById("srv-1")).thenReturn(server());
        when(mcpAgentClient.syncServer("srv-1")).thenReturn(syncResult(true, List.of(
                new ToolDefinition("search", "检索", Map.of()))));
        when(accessService.rules("u-1", "admin", "srv-1"))
                .thenReturn(new ToolAccessService.Rules(List.of(), List.of()));

        ServerTestVO vo = service.test(principal, "srv-1");

        assertThat(vo.reachable()).isTrue();
        assertThat(vo.errorCode()).isNull();
        assertThat(vo.tools()).hasSize(1);
        assertThat(vo.tools().get(0).name()).isEqualTo("weather.search");
    }

    @Test
    void sync_throws_unavailable_after_persisting_unhealthy() {
        when(serverMapper.selectById("srv-1")).thenReturn(server());
        when(agent.mockEnabled()).thenReturn(false);
        when(mcpAgentClient.syncServer("srv-1"))
                .thenReturn(new HttpMcpAgentClient.SyncResult(false, McpServer.UNHEALTHY,
                        List.of(), 3000L, 1761696000000L, "40005", "upstream unavailable"));

        assertThatThrownBy(() -> service.sync(principal, "srv-1"))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getErrorCode())
                .isEqualTo(ErrorCode.MCP_UNAVAILABLE);
        McpServer saved = captureUpdated();
        assertThat(saved.getHealthStatus()).isEqualTo(McpServer.UNHEALTHY);
        assertThat(service.catalogOf(saved)).isEmpty();
    }

    @Test
    void sync_returns_agent_tools_and_timestamp() {
        when(serverMapper.selectById("srv-1")).thenReturn(server());
        when(mcpAgentClient.syncServer("srv-1")).thenReturn(syncResult(true, List.of(
                new ToolDefinition("search", "检索", Map.of()))));
        when(accessService.rules("u-1", "admin", "srv-1"))
                .thenReturn(new ToolAccessService.Rules(List.of(), List.of()));

        ServerSyncVO vo = service.sync(principal, "srv-1");

        assertThat(vo.syncedAt()).isEqualTo(1761696000000L);
        assertThat(vo.tools()).hasSize(1);
        assertThat(vo.tools().get(0).name()).isEqualTo("weather.search");
    }

    private McpServer captureUpdated() {
        org.mockito.ArgumentCaptor<McpServer> captor = org.mockito.ArgumentCaptor.forClass(McpServer.class);
        verify(serverMapper, org.mockito.Mockito.atLeastOnce()).updateById(captor.capture());
        return captor.getValue();
    }

    private static HttpMcpAgentClient.SyncResult syncResult(boolean reachable,
                                                            List<ToolDefinition> tools) {
        return new HttpMcpAgentClient.SyncResult(reachable,
                reachable ? McpServer.HEALTHY : McpServer.UNHEALTHY,
                tools, 42L, 1761696000000L, reachable ? null : "40005",
                reachable ? null : "upstream unavailable");
    }

    private static McpServer server() {
        McpServer server = new McpServer();
        server.setId("srv-1");
        server.setName("天气服务");
        server.setSlug("weather");
        server.setTransport(McpServer.TRANSPORT_STDIO);
        server.setCommand("python");
        server.setEnabled(true);
        server.setHealthStatus(McpServer.UNKNOWN);
        return server;
    }

    private static CreateMcpServerRequest request() {
        return new CreateMcpServerRequest("天气服务", "weather", "stdio", "python",
                List.of("-m", "weather"), Map.of(), null, Map.of(), 10000, true);
    }
}
