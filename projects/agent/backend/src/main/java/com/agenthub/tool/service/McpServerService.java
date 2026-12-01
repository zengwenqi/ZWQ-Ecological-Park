package com.agenthub.tool.service;

import com.agenthub.auth.security.AuthPrincipal;
import com.agenthub.common.crypto.RsaCipher;
import com.agenthub.common.error.BusinessException;
import com.agenthub.common.error.ErrorCode;
import com.agenthub.common.util.Ulid;
import com.agenthub.config.AppProperties;
import com.agenthub.tool.agent.HttpMcpAgentClient;
import com.agenthub.tool.dto.CreateMcpServerRequest;
import com.agenthub.tool.dto.UpdateMcpServerRequest;
import com.agenthub.tool.entity.AuditLog;
import com.agenthub.tool.entity.McpServer;
import com.agenthub.tool.entity.ToolCatalog;
import com.agenthub.tool.entity.ToolDefinition;
import com.agenthub.tool.entity.ToolPermission;
import com.agenthub.tool.mapper.McpServerMapper;
import com.agenthub.tool.mapper.ToolPermissionMapper;
import com.agenthub.tool.vo.McpServerListVO;
import com.agenthub.tool.vo.McpServerVO;
import com.agenthub.tool.vo.ServerSyncVO;
import com.agenthub.tool.vo.ServerTestVO;
import com.agenthub.tool.vo.ToolVO;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * MCP 服务管理，接口见 05 §12.4 T-01~T-07。
 *
 * <p>连接测试对 http 服务做真实可达性探测，对 stdio 服务只校验启动命令；
 * 工具清单使用预置目录模拟 {@code tools/list}，接入 Python 后替换本类即可。</p>
 */
@Service
public class McpServerService {

    private static final Logger log = LoggerFactory.getLogger(McpServerService.class);

    private static final int DEFAULT_TIMEOUT_MS = 10_000;
    private static final int MIN_TIMEOUT_MS = 1_000;
    private static final int MAX_TIMEOUT_MS = 60_000;
    private static final int PROBE_TIMEOUT_MS = 3_000;
    /** 单轮透传给智能面的工具上限，与 docs/04 §9.5 及 Python 请求模型一致 */
    private static final int MAX_ALLOWED_TOOLS = 50;

    private final McpServerMapper serverMapper;
    private final ToolPermissionMapper permissionMapper;
    private final ToolAccessService accessService;
    private final AuditLogService auditLogService;
    private final AppProperties properties;
    private final HttpMcpAgentClient mcpAgentClient;
    private final RsaCipher rsaCipher;

    public McpServerService(McpServerMapper serverMapper,
                            ToolPermissionMapper permissionMapper,
                            ToolAccessService accessService,
                            AuditLogService auditLogService,
                            AppProperties properties,
                            HttpMcpAgentClient mcpAgentClient,
                            RsaCipher rsaCipher) {
        this.serverMapper = serverMapper;
        this.permissionMapper = permissionMapper;
        this.accessService = accessService;
        this.auditLogService = auditLogService;
        this.properties = properties;
        this.mcpAgentClient = mcpAgentClient;
        this.rsaCipher = rsaCipher;
    }

    /**
     * Mock 模式使用本地探活与预置工具目录；真实模式以 Python I-13 返回为准（05 §13.6）。
     */
    public boolean mockMode() {
        AppProperties.Agent agent = properties == null ? null : properties.agent();
        return agent == null || agent.mockEnabled();
    }

    public McpServerListVO list(AuthPrincipal principal) {
        boolean admin = accessService.isAdmin(principal.role());
        var query = Wrappers.<McpServer>lambdaQuery().orderByDesc(McpServer::getCreatedAt);
        if (!admin) {
            query.eq(McpServer::getEnabled, true).eq(McpServer::getHealthStatus, McpServer.HEALTHY);
        }
        List<McpServer> servers = serverMapper.selectList(query);
        return new McpServerListVO(servers.stream().map(server -> toVo(server, principal, admin)).toList());
    }

    public McpServerVO detail(AuthPrincipal principal, String id) {
        accessService.requireAdmin(principal);
        return toVo(require(id), principal, true);
    }

    public McpServerVO create(AuthPrincipal principal, CreateMcpServerRequest request) {
        accessService.requireAdmin(principal);
        String slug = request.slug().trim();
        requireSlugAvailable(slug, null);
        McpPolicy.validateConfig(request.transport(), request.command(), request.url());

        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        McpServer server = new McpServer();
        server.setId(Ulid.generate());
        server.setName(request.name().trim());
        server.setSlug(slug);
        server.setTransport(request.transport());
        server.setCommand(trimToNull(request.command()));
        server.setArgsJson(request.args() == null ? List.of() : request.args());
        server.setEnvJson(decryptEnvHeaders(request.env() == null ? Map.of() : request.env()));
        server.setUrl(trimToNull(request.url()));
        server.setHeadersJson(decryptEnvHeaders(request.headers() == null ? Map.of() : request.headers()));
        server.setEnabled(request.enabled() == null || request.enabled());
        server.setTimeoutMs(normalizeTimeout(request.timeoutMs()));
        server.setToolsJson(ToolCatalog.of(List.of()));
        server.setCreatedBy(principal.userId());
        server.setCreatedAt(now);
        server.setUpdatedAt(now);
        server.setDeleted(0);

        boolean mock = mockMode();
        if (mock) {
            Probe probe = probe(server);
            server.setHealthStatus(probe.health());
            server.setLastCheckAt(now);
            server.setToolsJson(ToolCatalog.of(MockToolCatalog.presets(slug)));
            serverMapper.insert(server);
        } else {
            // 契约：注册后自动测试连接并同步工具；Python 按 serverId 读取配置，需先落库
            server.setHealthStatus(McpServer.UNKNOWN);
            server.setLastCheckAt(now);
            serverMapper.insert(server);
            applySync(server, mcpAgentClient.syncServer(server.getId()));
        }
        String health = server.getHealthStatus();

        // 注册者角色自动获得全部工具授权，避免默认拒绝导致无人可用；其他主体仍按默认拒绝
        grantAdminRole(server.getId(), principal.userId(), now);
        auditLogService.record(principal.userId(), AuditLog.ACTION_SERVER_CREATE,
                "mcp_server", server.getId(),
                Map.of("name", server.getName(), "slug", slug, "transport", server.getTransport(),
                        "healthStatus", health == null ? McpServer.UNKNOWN : health), true);
        log.info("MCP 服务注册 admin={} serverId={} slug={} health={} tools={}",
                principal.userId(), server.getId(), slug, health, catalogOf(server).size());
        return toVo(server, principal, true);
    }

    public McpServerVO update(AuthPrincipal principal, String id, UpdateMcpServerRequest request) {
        accessService.requireAdmin(principal);
        McpServer server = require(id);

        if (request.name() != null) {
            server.setName(request.name().trim());
        }
        if (request.slug() != null) {
            String slug = request.slug().trim();
            if (!slug.equals(server.getSlug())) {
                requireSlugAvailable(slug, server.getId());
                server.setSlug(slug);
            }
        }
        if (request.transport() != null) {
            server.setTransport(request.transport());
        }
        if (request.command() != null) {
            server.setCommand(trimToNull(request.command()));
        }
        if (request.args() != null) {
            server.setArgsJson(request.args());
        }
        if (request.url() != null) {
            server.setUrl(trimToNull(request.url()));
        }
        if (request.env() != null) {
            server.setEnvJson(mergeSecrets(server.getEnvJson(), decryptEnvHeaders(request.env())));
        }
        if (request.headers() != null) {
            server.setHeadersJson(mergeSecrets(server.getHeadersJson(), decryptEnvHeaders(request.headers())));
        }
        if (request.timeoutMs() != null) {
            server.setTimeoutMs(normalizeTimeout(request.timeoutMs()));
        }
        if (request.enabled() != null) {
            server.setEnabled(request.enabled());
        }
        McpPolicy.validateConfig(server.getTransport(), server.getCommand(), server.getUrl());
        server.setUpdatedAt(LocalDateTime.now(ZoneOffset.UTC));
        serverMapper.updateById(server);

        auditLogService.record(principal.userId(), AuditLog.ACTION_SERVER_UPDATE,
                "mcp_server", server.getId(),
                Map.of("name", server.getName(), "enabled", Boolean.TRUE.equals(server.getEnabled())), true);
        return toVo(server, principal, true);
    }

    /**
     * 删除服务：软删服务本身，同时清理授权与工具缓存。
     */
    public void delete(AuthPrincipal principal, String id) {
        accessService.requireAdmin(principal);
        McpServer server = require(id);
        serverMapper.deleteById(id);
        permissionMapper.delete(Wrappers.<ToolPermission>lambdaQuery()
                .eq(ToolPermission::getServerId, id));
        auditLogService.record(principal.userId(), AuditLog.ACTION_SERVER_DELETE,
                "mcp_server", id, Map.of("slug", server.getSlug()), true);
        log.info("MCP 服务删除 admin={} serverId={}", principal.userId(), id);
    }

    public ServerTestVO test(AuthPrincipal principal, String id) {
        accessService.requireAdmin(principal);
        McpServer server = require(id);
        if (!mockMode()) {
            HttpMcpAgentClient.SyncResult result = mcpAgentClient.syncServer(id);
            applySync(server, result);
            auditLogService.record(principal.userId(), AuditLog.ACTION_SERVER_TEST,
                    "mcp_server", id,
                    Map.of("reachable", result.reachable(), "latencyMs", result.durationMs(),
                            "healthStatus", server.getHealthStatus()), result.reachable());
            return new ServerTestVO(result.reachable(), result.durationMs(), toolsOf(server, principal),
                    result.reachable() ? null : ErrorCode.MCP_UNAVAILABLE.getCode(),
                    result.reachable() ? null : failureMessage(result.errorMessage()));
        }
        Probe probe = probe(server);
        server.setHealthStatus(probe.health());
        server.setLastCheckAt(LocalDateTime.now(ZoneOffset.UTC));
        if (catalogOf(server).isEmpty()) {
            server.setToolsJson(ToolCatalog.of(MockToolCatalog.presets(server.getSlug())));
        }
        serverMapper.updateById(server);

        auditLogService.record(principal.userId(), AuditLog.ACTION_SERVER_TEST,
                "mcp_server", id,
                Map.of("reachable", probe.reachable(), "latencyMs", probe.latencyMs(),
                        "healthStatus", probe.health()), probe.reachable());
        return new ServerTestVO(probe.reachable(), probe.latencyMs(), toolsOf(server, principal),
                probe.reachable() ? null : ErrorCode.MCP_UNAVAILABLE.getCode(),
                probe.reachable() ? null : failureMessage(null));
    }

    public ServerSyncVO sync(AuthPrincipal principal, String id) {
        accessService.requireAdmin(principal);
        McpServer server = require(id);
        if (!mockMode()) {
            HttpMcpAgentClient.SyncResult result = mcpAgentClient.syncServer(id);
            applySync(server, result);
            auditLogService.record(principal.userId(), AuditLog.ACTION_SERVER_UPDATE,
                    "mcp_server", id, Map.of("action", "sync", "toolCount", catalogOf(server).size(),
                            "healthStatus", server.getHealthStatus()), result.reachable());
            log.info("MCP 工具同步 admin={} serverId={} tools={} health={}",
                    principal.userId(), id, catalogOf(server).size(), server.getHealthStatus());
            if (!result.reachable()) {
                throw new BusinessException(ErrorCode.MCP_UNAVAILABLE, failureMessage(result.errorMessage()));
            }
            return new ServerSyncVO(toolsOf(server, principal), result.syncedAt());
        }
        server.setToolsJson(ToolCatalog.of(MockToolCatalog.presets(server.getSlug())));
        server.setUpdatedAt(LocalDateTime.now(ZoneOffset.UTC));
        serverMapper.updateById(server);
        auditLogService.record(principal.userId(), AuditLog.ACTION_SERVER_UPDATE,
                "mcp_server", id, Map.of("action", "sync", "toolCount", catalogOf(server).size()), true);
        log.info("MCP 工具同步 admin={} serverId={} tools={}", principal.userId(), id, catalogOf(server).size());
        return new ServerSyncVO(toolsOf(server, principal), System.currentTimeMillis());
    }

    public McpServer require(String id) {
        McpServer server = serverMapper.selectById(id);
        if (server == null) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "MCP 服务不存在");
        }
        return server;
    }

    public List<ToolDefinition> catalogOf(McpServer server) {
        return server.getToolsJson() == null ? List.of() : server.getToolsJson().safeTools();
    }

    public List<ToolVO> toolsOf(McpServer server, AuthPrincipal principal) {
        ToolAccessService.Rules rules = accessService.rules(
                principal.userId(), principal.role(), server.getId());
        List<ToolVO> tools = new ArrayList<>();
        for (ToolDefinition definition : catalogOf(server)) {
            tools.add(new ToolVO(
                    server.getSlug() + "." + definition.toolName(),
                    server.getId(),
                    server.getName(),
                    definition.description() == null ? "" : definition.description(),
                    definition.parameters(),
                    rules.allows(server.getSlug() + "." + definition.toolName()),
                    server.getHealthStatus() == null ? McpServer.UNKNOWN : server.getHealthStatus()));
        }
        return tools;
    }

    /**
     * 统计用户在启用服务上已授权的工具数，作为意图路由的 {@code allowedToolCount}（05 §13.1）。
     *
     * <p>停用服务不计入，与工具市场展示口径一致；健康状态不参与计数，
     * 避免探活抖动让工具类问题被误判为普通问答。</p>
     */
    public int countAuthorizedTools(String userId, String roleCode) {
        List<McpServer> servers = serverMapper.selectList(Wrappers.<McpServer>lambdaQuery()
                .eq(McpServer::getEnabled, true));
        int count = 0;
        for (McpServer server : servers) {
            ToolAccessService.Rules rules = accessService.rules(userId, roleCode, server.getId());
            String prefix = server.getSlug() + ".";
            for (ToolDefinition definition : catalogOf(server)) {
                if (rules.allows(prefix + definition.toolName())) {
                    count++;
                }
            }
        }
        return count;
    }

    /**
     * 组装单轮对话可用的工具逻辑名清单，供 {@code /chat/stream} 透传给智能面（docs/04 §9.5）。
     *
     * <p>与 {@link #countAuthorizedTools} 的口径差异：这里只取启用且非 unhealthy 的服务，
     * 避免把探活失败的服务交给模型；名称为小写点号逻辑名、去重且最多 50 个。</p>
     */
    public List<String> authorizedToolNames(String userId, String roleCode) {
        if (!StringUtils.hasText(userId)) {
            return List.of();
        }
        List<McpServer> servers = serverMapper.selectList(Wrappers.<McpServer>lambdaQuery()
                .eq(McpServer::getEnabled, true)
                .and(query -> query.ne(McpServer::getHealthStatus, McpServer.UNHEALTHY)
                        .or().isNull(McpServer::getHealthStatus)));
        LinkedHashSet<String> names = new LinkedHashSet<>();
        for (McpServer server : servers) {
            ToolAccessService.Rules rules = accessService.rules(userId, roleCode, server.getId());
            String prefix = server.getSlug() + ".";
            for (ToolDefinition definition : catalogOf(server)) {
                String toolName = prefix + definition.toolName();
                if (!rules.allows(toolName)) {
                    continue;
                }
                names.add(toolName.toLowerCase(Locale.ROOT));
                if (names.size() >= MAX_ALLOWED_TOOLS) {
                    return List.copyOf(names);
                }
            }
        }
        return List.copyOf(names);
    }

    private McpServerVO toVo(McpServer server, AuthPrincipal principal, boolean admin) {
        List<ToolVO> tools = toolsOf(server, principal);
        Long lastCheckAt = server.getLastCheckAt() == null ? null
                : server.getLastCheckAt().toInstant(ZoneOffset.UTC).toEpochMilli();
        int timeoutMs = server.getTimeoutMs() == null ? DEFAULT_TIMEOUT_MS : server.getTimeoutMs();
        String health = server.getHealthStatus() == null ? McpServer.UNKNOWN : server.getHealthStatus();
        if (!admin) {
            return new McpServerVO(server.getId(), server.getName(), server.getSlug(), server.getTransport(),
                    null, null, null, null, null, Boolean.TRUE.equals(server.getEnabled()),
                    health, lastCheckAt, timeoutMs, tools);
        }
        return new McpServerVO(server.getId(), server.getName(), server.getSlug(), server.getTransport(),
                server.getCommand(), server.getArgsJson(), mask(server.getEnvJson()),
                server.getUrl(), mask(server.getHeadersJson()), Boolean.TRUE.equals(server.getEnabled()),
                health, lastCheckAt, timeoutMs, tools);
    }

    /**
     * 回写 I-13 结果：健康状态与工具清单以智能面返回为准，探活失败时清空工具。
     */
    private void applySync(McpServer server, HttpMcpAgentClient.SyncResult result) {
        long syncedAt = result.syncedAt() > 0 ? result.syncedAt() : System.currentTimeMillis();
        LocalDateTime checkedAt = LocalDateTime.ofInstant(Instant.ofEpochMilli(syncedAt), ZoneOffset.UTC);
        server.setHealthStatus(StringUtils.hasText(result.healthStatus())
                ? result.healthStatus() : McpServer.UNHEALTHY);
        server.setToolsJson(ToolCatalog.of(result.tools()));
        server.setLastCheckAt(checkedAt);
        server.setUpdatedAt(checkedAt);
        serverMapper.updateById(server);
    }

    /** 失败时优先展示智能面返回的具体原因，避免前端只看到笼统错误码。 */
    private String failureMessage(String detail) {
        return StringUtils.hasText(detail) ? detail : ErrorCode.MCP_UNAVAILABLE.getMessage();
    }

    private Probe probe(McpServer server) {
        if (McpServer.TRANSPORT_STDIO.equals(server.getTransport())) {
            boolean configured = StringUtils.hasText(server.getCommand());
            return new Probe(configured, 0L, configured ? McpServer.UNKNOWN : McpServer.UNHEALTHY);
        }
        long startedAt = System.currentTimeMillis();
        try {
            HttpClient client = HttpClient.newBuilder()
                    .connectTimeout(Duration.ofMillis(PROBE_TIMEOUT_MS))
                    .build();
            HttpRequest request = HttpRequest.newBuilder(URI.create(server.getUrl()))
                    .timeout(Duration.ofMillis(PROBE_TIMEOUT_MS))
                    .GET()
                    .build();
            client.send(request, HttpResponse.BodyHandlers.discarding());
            return new Probe(true, System.currentTimeMillis() - startedAt, McpServer.HEALTHY);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            return new Probe(false, System.currentTimeMillis() - startedAt, McpServer.UNHEALTHY);
        } catch (Exception ex) {
            log.debug("MCP 探活失败 url={} error={}", server.getUrl(), ex.toString());
            return new Probe(false, System.currentTimeMillis() - startedAt, McpServer.UNHEALTHY);
        }
    }

    private void grantAdminRole(String serverId, String actorId, LocalDateTime now) {
        String adminRoleId = accessService.roleId("admin");
        if (adminRoleId == null) {
            return;
        }
        long exists = permissionMapper.selectCount(Wrappers.<ToolPermission>lambdaQuery()
                .eq(ToolPermission::getSubjectType, ToolPermission.SUBJECT_ROLE)
                .eq(ToolPermission::getSubjectId, adminRoleId)
                .eq(ToolPermission::getServerId, serverId));
        if (exists > 0) {
            return;
        }
        ToolPermission permission = new ToolPermission();
        permission.setId(Ulid.generate());
        permission.setSubjectType(ToolPermission.SUBJECT_ROLE);
        permission.setSubjectId(adminRoleId);
        permission.setServerId(serverId);
        permission.setToolName(ToolPermission.ALL_TOOLS);
        permission.setAllowed(true);
        permission.setCreatedBy(actorId);
        permission.setCreatedAt(now);
        permission.setUpdatedAt(now);
        permissionMapper.insert(permission);
    }

    private void requireSlugAvailable(String slug, String excludeId) {
        Long count = serverMapper.selectCount(Wrappers.<McpServer>lambdaQuery()
                .eq(McpServer::getSlug, slug)
                .ne(excludeId != null, McpServer::getId, excludeId));
        if (count != null && count > 0) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "slug 已被占用");
        }
    }

    /**
     * 前端 RSA 加密传输：env/headers 值为 {@code AH1.} 分段密文时解密，
     * 明文（含掩码回填 "****"）原样保留，兼容模板安装透传与服务编辑回填。
     */
    private Map<String, String> decryptEnvHeaders(Map<String, String> values) {
        Map<String, String> decrypted = new LinkedHashMap<>();
        values.forEach((key, value) -> decrypted.put(key,
                value == null ? null : rsaCipher.decryptIfWrapped(value)));
        return decrypted;
    }

    /**
     * 掩码值 {@code ****} 表示前端未修改该键，保留库中原值；空对象表示清空。
     */
    private Map<String, String> mergeSecrets(Map<String, String> current, Map<String, String> incoming) {
        if (incoming.isEmpty()) {
            return new LinkedHashMap<>();
        }
        Map<String, String> merged = new LinkedHashMap<>(current == null ? Map.of() : current);
        incoming.forEach((key, value) -> {
            if (McpServer.MASK.equals(value) && merged.containsKey(key)) {
                return;
            }
            merged.put(key, value == null ? "" : value);
        });
        return merged;
    }

    private Map<String, String> mask(Map<String, String> secrets) {
        if (secrets == null) {
            return null;
        }
        Map<String, String> masked = new LinkedHashMap<>();
        secrets.keySet().forEach(key -> masked.put(key, McpServer.MASK));
        return masked;
    }

    private static int normalizeTimeout(Integer timeoutMs) {
        if (timeoutMs == null) {
            return DEFAULT_TIMEOUT_MS;
        }
        return Math.min(Math.max(timeoutMs, MIN_TIMEOUT_MS), MAX_TIMEOUT_MS);
    }

    private static String trimToNull(String value) {
        return StringUtils.hasText(value) ? value.trim() : null;
    }

    private record Probe(boolean reachable, long latencyMs, String health) {
    }
}
