package com.agenthub.tool.service;

import com.agenthub.auth.security.AuthPrincipal;
import com.agenthub.common.error.BusinessException;
import com.agenthub.common.error.ErrorCode;
import com.agenthub.notification.NotificationService;
import com.agenthub.tool.dto.InstallTemplateRequest;
import com.agenthub.tool.dto.PublishTemplateVersionRequest;
import com.agenthub.tool.dto.RateTemplateRequest;
import com.agenthub.tool.entity.McpServer;
import com.agenthub.tool.entity.McpTemplate;
import com.agenthub.tool.entity.McpTemplateRating;
import com.agenthub.tool.entity.TemplateParam;
import com.agenthub.tool.entity.TemplateParams;
import com.agenthub.tool.mapper.McpServerMapper;
import com.agenthub.tool.mapper.McpTemplateMapper;
import com.agenthub.tool.mapper.McpTemplateRatingMapper;
import com.agenthub.tool.mapper.McpTemplateVersionMapper;
import com.agenthub.tool.mapper.ToolCallLogMapper;
import com.agenthub.tool.vo.McpInstallResultVO;
import com.agenthub.tool.vo.McpRatingVO;
import com.agenthub.tool.vo.McpServerVO;
import com.agenthub.tool.vo.McpTemplateDetailVO;
import com.agenthub.tool.vo.McpTemplateListVO;
import com.agenthub.user.mapper.UserMapper;
import com.agenthub.user.service.UserService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * MCP 服务市场：模板列表、安装/卸载、升级、评分与版本发布的核心分支。
 */
class McpMarketServiceTest {

    private final McpTemplateMapper templateMapper = mock(McpTemplateMapper.class);
    private final McpTemplateVersionMapper versionMapper = mock(McpTemplateVersionMapper.class);
    private final McpTemplateRatingMapper ratingMapper = mock(McpTemplateRatingMapper.class);
    private final McpServerMapper serverMapper = mock(McpServerMapper.class);
    private final ToolCallLogMapper callLogMapper = mock(ToolCallLogMapper.class);
    private final McpServerService serverService = mock(McpServerService.class);
    private final ToolAccessService accessService = mock(ToolAccessService.class);
    private final AuditLogService auditLogService = mock(AuditLogService.class);
    private final UserService userService = mock(UserService.class);
    private final UserMapper userMapper = mock(UserMapper.class);
    private final NotificationService notificationService = mock(NotificationService.class);

    private final AuthPrincipal principal =
            new AuthPrincipal("u-1", "admin", "admin", "jti", Instant.now(), "session-1", "web");

    private final McpMarketService service = new McpMarketService(templateMapper, versionMapper,
            ratingMapper, serverMapper, callLogMapper, serverService, accessService, auditLogService,
            userService, userMapper, notificationService);

    @BeforeEach
    void setUp() {
        when(accessService.isAdmin("admin")).thenReturn(true);
    }

    @Test
    void list_marks_installed_and_upgrade_available() {
        when(templateMapper.selectList(any())).thenReturn(List.of(template("t-1", "1.2.0")));
        when(serverMapper.selectList(any())).thenReturn(List.of(server("srv-1", "t-1", "1.1.0")));
        when(ratingMapper.selectList(any())).thenReturn(List.of(rating("t-1", "u-1", 4)));

        McpTemplateListVO result = service.list(principal, null, null);

        assertThat(result.items()).hasSize(1);
        var item = result.items().get(0);
        assertThat(item.installed()).isTrue();
        assertThat(item.installedServerId()).isEqualTo("srv-1");
        assertThat(item.installedVersion()).isEqualTo("1.1.0");
        assertThat(item.upgradeAvailable()).isTrue();
        assertThat(item.myScore()).isEqualTo(4);
    }

    @Test
    void install_rejects_when_template_already_installed() {
        when(templateMapper.selectById("t-1")).thenReturn(template("t-1", "1.2.0"));
        when(serverMapper.selectList(any())).thenReturn(List.of(server("srv-1", "t-1", "1.2.0")));

        assertThatThrownBy(() -> service.install(principal, "t-1", installRequest()))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getErrorCode())
                .isEqualTo(ErrorCode.MCP_TEMPLATE_INSTALLED);
        verify(serverService, never()).create(any(), any());
    }

    @Test
    void install_rejects_missing_required_param() {
        McpTemplate template = template("t-1", "1.2.0");
        template.setParamsJson(TemplateParams.of(List.of(
                new TemplateParam("WEATHER_KEY", "天气密钥", true, true, "env", ""))));
        when(templateMapper.selectById("t-1")).thenReturn(template);
        when(serverMapper.selectList(any())).thenReturn(List.of());

        assertThatThrownBy(() -> service.install(principal, "t-1", installRequest()))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getErrorCode())
                .isEqualTo(ErrorCode.MCP_CONFIG_INVALID);
        verify(serverService, never()).create(any(), any());
    }

    @Test
    void install_binds_template_and_increments_install_count() {
        when(templateMapper.selectById("t-1")).thenReturn(template("t-1", "1.2.0"));
        when(serverMapper.selectList(any())).thenReturn(List.of());
        when(serverService.create(any(), any())).thenReturn(serverVo("srv-1"));
        McpServer created = server("srv-1", null, null);
        when(serverMapper.selectById("srv-1")).thenReturn(created);

        McpInstallResultVO result = service.install(principal, "t-1", installRequest());

        assertThat(result.serverId()).isEqualTo("srv-1");
        assertThat(result.version()).isEqualTo("1.2.0");
        ArgumentCaptor<McpServer> serverCaptor = ArgumentCaptor.forClass(McpServer.class);
        verify(serverMapper).updateById(serverCaptor.capture());
        assertThat(serverCaptor.getValue().getTemplateId()).isEqualTo("t-1");
        assertThat(serverCaptor.getValue().getTemplateVersion()).isEqualTo("1.2.0");
        ArgumentCaptor<McpTemplate> templateCaptor = ArgumentCaptor.forClass(McpTemplate.class);
        verify(templateMapper).updateById(templateCaptor.capture());
        assertThat(templateCaptor.getValue().getInstallCount()).isEqualTo(3);
    }

    @Test
    void uninstall_requires_installed_server_and_decrements_count() {
        when(templateMapper.selectById("t-1")).thenReturn(template("t-1", "1.2.0"));
        when(serverMapper.selectList(any())).thenReturn(List.of());

        assertThatThrownBy(() -> service.uninstall(principal, "t-1"))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getErrorCode())
                .isEqualTo(ErrorCode.MCP_TEMPLATE_NOT_INSTALLED);

        when(serverMapper.selectList(any())).thenReturn(List.of(server("srv-1", "t-1", "1.2.0")));
        service.uninstall(principal, "t-1");

        verify(serverService).delete(principal, "srv-1");
        ArgumentCaptor<McpTemplate> captor = ArgumentCaptor.forClass(McpTemplate.class);
        verify(templateMapper).updateById(captor.capture());
        assertThat(captor.getValue().getInstallCount()).isEqualTo(1);
    }

    @Test
    void upgrade_rejects_when_instance_is_up_to_date() {
        when(templateMapper.selectById("t-1")).thenReturn(template("t-1", "1.2.0"));
        when(serverMapper.selectList(any())).thenReturn(List.of(server("srv-1", "t-1", "1.2.0")));

        assertThatThrownBy(() -> service.upgrade(principal, "t-1"))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getErrorCode())
                .isEqualTo(ErrorCode.MCP_TEMPLATE_UP_TO_DATE);
    }

    @Test
    void upgrade_overwrites_config_and_keeps_user_env() {
        McpTemplate template = template("t-1", "1.2.0");
        template.setParamsJson(TemplateParams.of(List.of(
                new TemplateParam("WEATHER_KEY", "天气密钥", true, true, "env", ""))));
        McpServer server = server("srv-1", "t-1", "1.1.0");
        server.setEnvJson(Map.of("WEATHER_KEY", "user-secret"));
        when(templateMapper.selectById("t-1")).thenReturn(template);
        when(serverMapper.selectList(any())).thenReturn(List.of(server));
        when(serverMapper.selectById("srv-1")).thenReturn(server);
        when(serverService.catalogOf(any())).thenReturn(List.of());

        var result = service.upgrade(principal, "t-1");

        assertThat(result.fromVersion()).isEqualTo("1.1.0");
        assertThat(result.toVersion()).isEqualTo("1.2.0");
        assertThat(result.synced()).isTrue();
        ArgumentCaptor<McpServer> captor = ArgumentCaptor.forClass(McpServer.class);
        verify(serverMapper).updateById(captor.capture());
        assertThat(captor.getValue().getTemplateVersion()).isEqualTo("1.2.0");
        assertThat(captor.getValue().getEnvJson()).containsEntry("WEATHER_KEY", "user-secret");
        verify(serverService).sync(principal, "srv-1");
    }

    @Test
    void publish_rejects_duplicate_version() {
        when(templateMapper.selectById("t-1")).thenReturn(template("t-1", "1.2.0"));
        when(versionMapper.selectCount(any())).thenReturn(1L);

        PublishTemplateVersionRequest request = new PublishTemplateVersionRequest(
                "1.2.0", "stdio", "python", List.of("-m", "mcp_servers.weather"),
                null, List.of(), 15000, "重复版本");

        assertThatThrownBy(() -> service.publishVersion(principal, "t-1", request))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getErrorCode())
                .isEqualTo(ErrorCode.MCP_TEMPLATE_VERSION_EXISTS);
        verify(templateMapper, never()).updateById(any(McpTemplate.class));
    }

    @Test
    void detail_returns_version_history_and_my_score() {
        McpTemplate template = template("t-1", "1.2.0");
        template.setParamsJson(TemplateParams.of(List.of(
                new TemplateParam("WEATHER_KEY", "天气密钥", true, true, "env", ""))));
        when(templateMapper.selectById("t-1")).thenReturn(template);
        when(serverMapper.selectList(any())).thenReturn(List.of());
        when(ratingMapper.selectOne(any())).thenReturn(rating("t-1", "u-1", 5));
        when(versionMapper.selectList(any())).thenReturn(List.of());

        McpTemplateDetailVO detail = service.detail(principal, "t-1");

        assertThat(detail.id()).isEqualTo("t-1");
        assertThat(detail.params()).hasSize(1);
        assertThat(detail.myScore()).isEqualTo(5);
        assertThat(detail.installed()).isFalse();
        assertThat(detail.versions()).isEmpty();
    }

    @Test
    void rate_upserts_and_recomputes_average() {
        McpTemplate template = template("t-1", "1.2.0");
        when(templateMapper.selectById("t-1")).thenReturn(template);
        when(ratingMapper.selectOne(any())).thenReturn(null);
        when(ratingMapper.selectList(any())).thenReturn(List.of(rating("t-1", "u-1", 5)));

        McpRatingVO result = service.rate(principal, "t-1", new RateTemplateRequest(5));

        assertThat(result.ratingAvg()).isEqualTo(5.0);
        assertThat(result.ratingCount()).isEqualTo(1);
        assertThat(result.myScore()).isEqualTo(5);
        verify(ratingMapper).insert(any(McpTemplateRating.class));
        ArgumentCaptor<McpTemplate> captor = ArgumentCaptor.forClass(McpTemplate.class);
        verify(templateMapper).updateById(captor.capture());
        assertThat(captor.getValue().getRatingSum()).isEqualTo(5);
        assertThat(captor.getValue().getRatingCount()).isEqualTo(1);
    }

    private static InstallTemplateRequest installRequest() {
        return new InstallTemplateRequest(null, null, Map.of(), Map.of(), true);
    }

    private static McpTemplate template(String id, String version) {
        McpTemplate template = new McpTemplate();
        template.setId(id);
        template.setName("天气查询");
        template.setSlug("weather");
        template.setSummary("按城市查询天气");
        template.setCategory("生活服务");
        template.setTransport("stdio");
        template.setCommand("python");
        template.setArgsJson(List.of("-m", "mcp_servers.weather"));
        template.setParamsJson(TemplateParams.of(List.of()));
        template.setTimeoutMs(15000);
        template.setVersion(version);
        template.setInstallCount(2);
        template.setRatingSum(4);
        template.setRatingCount(1);
        template.setEnabled(true);
        template.setCreatedAt(LocalDateTime.now(ZoneOffset.UTC));
        template.setUpdatedAt(LocalDateTime.now(ZoneOffset.UTC));
        return template;
    }

    private static McpServer server(String id, String templateId, String templateVersion) {
        McpServer server = new McpServer();
        server.setId(id);
        server.setName("天气查询");
        server.setSlug("weather");
        server.setTransport(McpServer.TRANSPORT_STDIO);
        server.setCommand("python");
        server.setArgsJson(List.of("-m", "mcp_servers.weather"));
        server.setEnvJson(Map.of());
        server.setHeadersJson(Map.of());
        server.setEnabled(true);
        server.setHealthStatus(McpServer.UNKNOWN);
        server.setTemplateId(templateId);
        server.setTemplateVersion(templateVersion);
        server.setTimeoutMs(15000);
        return server;
    }

    private static McpServerVO serverVo(String id) {
        return new McpServerVO(id, "天气查询", "weather", "stdio", "python",
                List.of("-m", "mcp_servers.weather"), Map.of(), null, Map.of(),
                true, McpServer.UNKNOWN, null, 15000, List.of());
    }

    private static McpTemplateRating rating(String templateId, String userId, int score) {
        McpTemplateRating rating = new McpTemplateRating();
        rating.setId("r-1");
        rating.setTemplateId(templateId);
        rating.setUserId(userId);
        rating.setScore(score);
        return rating;
    }
}
