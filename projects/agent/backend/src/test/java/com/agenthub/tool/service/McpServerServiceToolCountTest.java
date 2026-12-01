package com.agenthub.tool.service;

import com.agenthub.tool.agent.HttpMcpAgentClient;
import com.agenthub.common.crypto.RsaCipher;
import com.agenthub.tool.entity.McpServer;
import com.agenthub.tool.entity.ToolCatalog;
import com.agenthub.tool.entity.ToolDefinition;
import com.agenthub.tool.entity.ToolPermission;
import com.agenthub.tool.mapper.McpServerMapper;
import com.agenthub.tool.mapper.ToolPermissionMapper;
import com.agenthub.config.AppProperties;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * 意图路由的 {@code allowedToolCount} 统计规则。
 */
class McpServerServiceToolCountTest {

    private final McpServerMapper serverMapper = mock(McpServerMapper.class);
    private final ToolPermissionMapper permissionMapper = mock(ToolPermissionMapper.class);
    private final ToolAccessService accessService = mock(ToolAccessService.class);
    private final AuditLogService auditLogService = mock(AuditLogService.class);
    private final AppProperties properties = mock(AppProperties.class);
    private final HttpMcpAgentClient mcpAgentClient = mock(HttpMcpAgentClient.class);
    private final RsaCipher rsaCipher = mock(RsaCipher.class);
    private final McpServerService service =
            new McpServerService(serverMapper, permissionMapper, accessService, auditLogService,
                    properties, mcpAgentClient, rsaCipher);

    @Test
    void countsAuthorizedToolsAcrossServers() {
        McpServer weather = server("s-weather", "weather",
                new ToolDefinition("current", "实时天气", Map.of()),
                new ToolDefinition("forecast", "天气预报", Map.of()));
        McpServer docs = server("s-docs", "docs",
                new ToolDefinition("search", "文档检索", Map.of()));
        when(serverMapper.selectList(any())).thenReturn(List.of(weather, docs));
        when(accessService.rules("u-1", "user", "s-weather"))
                .thenReturn(new ToolAccessService.Rules(
                        List.of(rule("weather.current", true)), List.of()));
        when(accessService.rules("u-1", "user", "s-docs"))
                .thenReturn(new ToolAccessService.Rules(
                        List.of(), List.of(rule("*", true))));

        assertThat(service.countAuthorizedTools("u-1", "user")).isEqualTo(2);
    }

    @Test
    void explicitDenyWinsOverWildcardInSameLayer() {
        McpServer docs = server("s-docs", "docs",
                new ToolDefinition("search", "文档检索", Map.of()),
                new ToolDefinition("delete", "删除文档", Map.of()));
        when(serverMapper.selectList(any())).thenReturn(List.of(docs));
        when(accessService.rules(eq("u-1"), eq("user"), eq("s-docs")))
                .thenReturn(new ToolAccessService.Rules(
                        List.of(rule("*", true), rule("docs.delete", false)), List.of()));

        assertThat(service.countAuthorizedTools("u-1", "user")).isEqualTo(1);
    }

    @Test
    void returnsZeroWhenNoServerEnabled() {
        when(serverMapper.selectList(any())).thenReturn(List.of());

        assertThat(service.countAuthorizedTools("u-1", "user")).isZero();
    }

    @Test
    void defaultsToDenyWithoutAnyRule() {
        McpServer docs = server("s-docs", "docs",
                new ToolDefinition("search", "文档检索", Map.of()));
        when(serverMapper.selectList(any())).thenReturn(List.of(docs));
        when(accessService.rules("u-1", "user", "s-docs"))
                .thenReturn(new ToolAccessService.Rules(List.of(), List.of()));

        assertThat(service.countAuthorizedTools("u-1", "user")).isZero();
    }

    @Test
    void listsAuthorizedToolNamesForStream() {
        McpServer weather = server("s-weather", "weather",
                new ToolDefinition("current", "实时天气", Map.of()),
                new ToolDefinition("forecast", "天气预报", Map.of()));
        McpServer docs = server("s-docs", "docs",
                new ToolDefinition("search", "文档检索", Map.of()));
        when(serverMapper.selectList(any())).thenReturn(List.of(weather, docs));
        when(accessService.rules("u-1", "user", "s-weather"))
                .thenReturn(new ToolAccessService.Rules(
                        List.of(rule("weather.current", true)), List.of()));
        when(accessService.rules("u-1", "user", "s-docs"))
                .thenReturn(new ToolAccessService.Rules(
                        List.of(), List.of(rule("*", true))));

        assertThat(service.authorizedToolNames("u-1", "user"))
                .containsExactly("weather.current", "docs.search");
    }

    @Test
    void excludesExplicitlyDeniedToolsFromStreamList() {
        McpServer docs = server("s-docs", "docs",
                new ToolDefinition("search", "文档检索", Map.of()),
                new ToolDefinition("delete", "删除文档", Map.of()));
        when(serverMapper.selectList(any())).thenReturn(List.of(docs));
        when(accessService.rules(eq("u-1"), eq("user"), eq("s-docs")))
                .thenReturn(new ToolAccessService.Rules(
                        List.of(rule("*", true), rule("docs.delete", false)), List.of()));

        assertThat(service.authorizedToolNames("u-1", "user")).containsExactly("docs.search");
    }

    @Test
    void returnsEmptyToolNamesWithoutUser() {
        assertThat(service.authorizedToolNames(" ", "user")).isEmpty();
        verifyNoInteractions(serverMapper);
    }

    private static McpServer server(String id, String slug, ToolDefinition... tools) {
        McpServer server = new McpServer();
        server.setId(id);
        server.setSlug(slug);
        server.setName(slug);
        server.setEnabled(true);
        server.setToolsJson(ToolCatalog.of(List.of(tools)));
        return server;
    }

    private static ToolPermission rule(String toolName, boolean allowed) {
        ToolPermission permission = new ToolPermission();
        permission.setToolName(toolName);
        permission.setAllowed(allowed);
        return permission;
    }
}
