package com.agenthub.tool.service;

import com.agenthub.auth.security.AuthPrincipal;
import com.agenthub.common.api.PageResult;
import com.agenthub.common.api.Result;
import com.agenthub.common.error.BusinessException;
import com.agenthub.common.error.ErrorCode;
import com.agenthub.common.util.Ulid;
import com.agenthub.tool.agent.HttpMcpAgentClient;
import com.agenthub.tool.dto.ToolTestRequest;
import com.agenthub.tool.dto.UpdateToolPermissionsRequest;
import com.agenthub.tool.entity.AuditLog;
import com.agenthub.tool.entity.McpServer;
import com.agenthub.tool.entity.ToolCallLog;
import com.agenthub.tool.entity.ToolDefinition;
import com.agenthub.tool.entity.ToolPermission;
import com.agenthub.tool.mapper.McpServerMapper;
import com.agenthub.tool.mapper.ToolCallLogMapper;
import com.agenthub.tool.mapper.ToolPermissionMapper;
import com.agenthub.tool.vo.PermissionUpdateVO;
import com.agenthub.tool.vo.ToolCallLogVO;
import com.agenthub.tool.vo.ToolListVO;
import com.agenthub.tool.vo.ToolPermissionListVO;
import com.agenthub.tool.vo.ToolPermissionVO;
import com.agenthub.tool.vo.ToolTestVO;
import com.agenthub.tool.vo.ToolVO;
import com.agenthub.user.entity.Role;
import com.agenthub.user.entity.User;
import com.agenthub.user.mapper.RoleMapper;
import com.agenthub.user.mapper.UserMapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * 工具市场、试用、授权与调用审计，接口见 05 §12.4 T-08~T-12。
 *
 * <p>工具执行未接入真实 MCP 客户端时返回确定性结果，调用与授权都会写入
 * {@code tool_call_log}/{@code audit_log}，保证审计链路可验证。</p>
 */
@Service
public class ToolCatalogService {

    private static final Logger log = LoggerFactory.getLogger(ToolCatalogService.class);

    private static final int PAGE_SIZE_MAX = 100;
    private static final int EXPORT_MAX = 5000;
    private static final int DIGEST_MAX = 1024;
    private static final DateTimeFormatter EXPORT_TIME_FORMAT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    private final McpServerMapper serverMapper;
    private final ToolPermissionMapper permissionMapper;
    private final ToolCallLogMapper callLogMapper;
    private final UserMapper userMapper;
    private final RoleMapper roleMapper;
    private final McpServerService serverService;
    private final ToolAccessService accessService;
    private final AuditLogService auditLogService;
    private final ObjectMapper objectMapper;
    private final HttpMcpAgentClient mcpAgentClient;

    public ToolCatalogService(McpServerMapper serverMapper,
                              ToolPermissionMapper permissionMapper,
                              ToolCallLogMapper callLogMapper,
                              UserMapper userMapper,
                              RoleMapper roleMapper,
                              McpServerService serverService,
                              ToolAccessService accessService,
                              AuditLogService auditLogService,
                              ObjectMapper objectMapper,
                              HttpMcpAgentClient mcpAgentClient) {
        this.serverMapper = serverMapper;
        this.permissionMapper = permissionMapper;
        this.callLogMapper = callLogMapper;
        this.userMapper = userMapper;
        this.roleMapper = roleMapper;
        this.serverService = serverService;
        this.accessService = accessService;
        this.auditLogService = auditLogService;
        this.objectMapper = objectMapper;
        this.mcpAgentClient = mcpAgentClient;
    }

    /**
     * 工具市场：返回全部工具并携带 {@code authorized} 标识，未授权工具由前端置灰展示。
     */
    public ToolListVO market(AuthPrincipal principal) {
        List<McpServer> servers = serverMapper.selectList(Wrappers.<McpServer>lambdaQuery()
                .eq(McpServer::getEnabled, true)
                .orderByDesc(McpServer::getCreatedAt));
        List<ToolVO> tools = new ArrayList<>();
        for (McpServer server : servers) {
            tools.addAll(serverService.toolsOf(server, principal));
        }
        return new ToolListVO(tools);
    }

    /**
     * 试用工具：管理员专用，按名称定位服务与工具并校验必填参数。
     */
    public ToolTestVO test(AuthPrincipal principal, String toolName, ToolTestRequest request) {
        accessService.requireAdmin(principal);
        if (!StringUtils.hasText(toolName) || !toolName.contains(".")) {
            throw new BusinessException(ErrorCode.TOOL_NOT_FOUND);
        }
        String slug = toolName.substring(0, toolName.indexOf('.'));
        String bareName = toolName.substring(toolName.indexOf('.') + 1);
        McpServer server = serverMapper.selectOne(Wrappers.<McpServer>lambdaQuery()
                .eq(McpServer::getSlug, slug)
                .last("LIMIT 1"));
        if (server == null) {
            throw new BusinessException(ErrorCode.TOOL_NOT_FOUND);
        }
        if (!Boolean.TRUE.equals(server.getEnabled())) {
            throw new BusinessException(ErrorCode.MCP_UNAVAILABLE, "服务已停用");
        }
        ToolDefinition definition = serverService.catalogOf(server).stream()
                .filter(item -> item.toolName().equals(bareName))
                .findFirst()
                .orElseThrow(() -> new BusinessException(ErrorCode.TOOL_NOT_FOUND));
        Map<String, Object> arguments = request == null || request.arguments() == null
                ? Map.of() : request.arguments();
        requireArguments(definition, arguments);
        if (!accessService.isAuthorized(principal.userId(), principal.role(), server.getId(), slug + "." + bareName)) {
            throw new BusinessException(ErrorCode.TOOL_UNAUTHORIZED);
        }

        String fullName = slug + "." + bareName;
        if (!serverService.mockMode()) {
            return executeReal(principal, server, fullName, arguments);
        }

        long startedAt = System.currentTimeMillis();
        Map<String, Object> result = mockResult(bareName, arguments, server);
        long durationMs = System.currentTimeMillis() - startedAt;

        ToolCallLog callLog = new ToolCallLog();
        callLog.setId(Ulid.generate());
        String traceId = MDC.get(Result.TRACE_ID_MDC_KEY);
        callLog.setTraceId(traceId == null ? Ulid.generate() : traceId);
        callLog.setUserId(principal.userId());
        callLog.setServerId(server.getId());
        callLog.setToolName(fullName);
        callLog.setCallId(Ulid.generate());
        callLog.setArgsDigest(digest(arguments));
        callLog.setResultDigest(digest(result));
        callLog.setStatus(ToolCallLog.STATUS_SUCCESS);
        callLog.setDurationMs((int) durationMs);
        callLog.setCreatedAt(LocalDateTime.now(ZoneOffset.UTC));
        callLogMapper.insert(callLog);

        auditLogService.record(principal.userId(), AuditLog.ACTION_TOOL_CALL, "tool", fullName,
                Map.of("status", ToolCallLog.STATUS_SUCCESS, "durationMs", durationMs), true);
        log.info("工具试用 admin={} tool={} durationMs={}", principal.userId(), fullName, durationMs);
        return new ToolTestVO(fullName, ToolCallLog.STATUS_SUCCESS, durationMs, false, result);
    }

    /**
     * 真实模式：调用 Python I-14 执行工具，状态与错误码以智能面返回为准，
     * 失败同样落 {@code tool_call_log} 与审计后再抛出业务异常（05 §13.6）。
     */
    private ToolTestVO executeReal(AuthPrincipal principal,
                                   McpServer server,
                                   String fullName,
                                   Map<String, Object> arguments) {
        String callId = Ulid.generate();
        HttpMcpAgentClient.CallResult call = mcpAgentClient.callTool(
                server.getId(), fullName, principal.userId(), callId, arguments, server.getTimeoutMs());

        ToolCallLog callLog = new ToolCallLog();
        callLog.setId(Ulid.generate());
        String traceId = MDC.get(Result.TRACE_ID_MDC_KEY);
        callLog.setTraceId(traceId == null ? Ulid.generate() : traceId);
        callLog.setUserId(principal.userId());
        callLog.setServerId(server.getId());
        callLog.setToolName(fullName);
        callLog.setCallId(callId);
        callLog.setArgsDigest(digest(arguments));
        callLog.setResultDigest(truncateDigest(call.resultDigest()));
        callLog.setStatus(call.status());
        callLog.setDurationMs((int) call.durationMs());
        callLog.setErrorCode(call.errorCode());
        callLog.setCreatedAt(LocalDateTime.now(ZoneOffset.UTC));
        callLogMapper.insert(callLog);

        boolean success = ToolCallLog.STATUS_SUCCESS.equals(call.status());
        auditLogService.record(principal.userId(), AuditLog.ACTION_TOOL_CALL, "tool", fullName,
                Map.of("status", String.valueOf(call.status()), "durationMs", call.durationMs(),
                        "errorCode", call.errorCode() == null ? "" : call.errorCode()), success);
        log.info("工具试用 admin={} tool={} status={} durationMs={} errorCode={}",
                principal.userId(), fullName, call.status(), call.durationMs(), call.errorCode());
        if (!success) {
            throw new BusinessException(errorCodeOf(call.errorCode()));
        }
        return new ToolTestVO(fullName, call.status(), call.durationMs(), call.truncated(), call.result());
    }

    public PageResult<ToolCallLogVO> listCallLogs(String userId,
                                                  String toolName,
                                                  String status,
                                                  Long from,
                                                  Long to,
                                                  int page,
                                                  int size) {
        int currentPage = Math.max(1, page);
        int pageSize = Math.min(Math.max(1, size), PAGE_SIZE_MAX);
        var query = Wrappers.<ToolCallLog>lambdaQuery()
                .eq(StringUtils.hasText(userId), ToolCallLog::getUserId, userId)
                .eq(StringUtils.hasText(toolName), ToolCallLog::getToolName, toolName)
                .eq(StringUtils.hasText(status), ToolCallLog::getStatus, status);
        if (from != null) {
            query.ge(ToolCallLog::getCreatedAt, toUtc(from));
        }
        if (to != null) {
            query.le(ToolCallLog::getCreatedAt, toUtc(to));
        }
        long total = callLogMapper.selectCount(query);
        List<ToolCallLog> rows = callLogMapper.selectList(query
                .orderByDesc(ToolCallLog::getCreatedAt)
                .last("LIMIT " + pageSize + " OFFSET " + (long) (currentPage - 1) * pageSize));
        return new PageResult<>(toLogVos(rows), total, currentPage, pageSize);
    }

    /**
     * T-08：按当前筛选条件导出调用日志 CSV（最多 {@value #EXPORT_MAX} 条），由管理端下载。
     */
    public byte[] exportCallLogs(String userId, String toolName, String status, Long from, Long to) {
        var query = Wrappers.<ToolCallLog>lambdaQuery()
                .eq(StringUtils.hasText(userId), ToolCallLog::getUserId, userId)
                .eq(StringUtils.hasText(toolName), ToolCallLog::getToolName, toolName)
                .eq(StringUtils.hasText(status), ToolCallLog::getStatus, status);
        if (from != null) {
            query.ge(ToolCallLog::getCreatedAt, toUtc(from));
        }
        if (to != null) {
            query.le(ToolCallLog::getCreatedAt, toUtc(to));
        }
        List<ToolCallLog> rows = callLogMapper.selectList(query
                .orderByDesc(ToolCallLog::getCreatedAt)
                .last("LIMIT " + EXPORT_MAX));
        return renderCsv(toLogVos(rows));
    }

    /**
     * 生成带 BOM 的 UTF-8 CSV，便于 Excel 直接打开；字段统一加引号并转义内部引号。
     */
    static byte[] renderCsv(List<ToolCallLogVO> rows) {
        StringBuilder builder = new StringBuilder("\uFEFF");
        builder.append("时间,工具,调用人,状态,耗时(ms),入参摘要,链路\n");
        for (ToolCallLogVO row : rows) {
            builder.append(csvCell(formatExportTime(row.createdAt()))).append(',')
                    .append(csvCell(row.toolName())).append(',')
                    .append(csvCell(StringUtils.hasText(row.userName()) ? row.userName() : row.userId())).append(',')
                    .append(csvCell(row.status())).append(',')
                    .append(row.durationMs()).append(',')
                    .append(csvCell(row.argsDigest())).append(',')
                    .append(csvCell(row.traceId())).append('\n');
        }
        return builder.toString().getBytes(StandardCharsets.UTF_8);
    }

    private static String csvCell(String value) {
        if (value == null) {
            return "\"\"";
        }
        return "\"" + value.replace("\"", "\"\"").replace("\r", " ").replace("\n", " ") + "\"";
    }

    private static String formatExportTime(long millis) {
        return LocalDateTime.ofInstant(Instant.ofEpochMilli(millis), ZoneId.systemDefault())
                .format(EXPORT_TIME_FORMAT);
    }

    public ToolPermissionListVO permissions(String subjectType, String subjectId) {
        requireSubjectType(subjectType);
        String resolvedId = resolveSubjectId(subjectType, subjectId);
        List<ToolPermission> rows = permissionMapper.selectList(Wrappers.<ToolPermission>lambdaQuery()
                .eq(ToolPermission::getSubjectType, subjectType)
                .eq(ToolPermission::getSubjectId, resolvedId)
                .orderByAsc(ToolPermission::getServerId));
        Map<String, String> serverNames = serverNames(rows);
        return new ToolPermissionListVO(rows.stream()
                .map(row -> new ToolPermissionVO(row.getServerId(),
                        serverNames.getOrDefault(row.getServerId(), ""),
                        row.getToolName(), Boolean.TRUE.equals(row.getAllowed())))
                .toList());
    }

    /**
     * 整体替换某主体的授权：先删后插，未列出的工具视为默认拒绝。
     */
    @Transactional
    public PermissionUpdateVO updatePermissions(AuthPrincipal principal, UpdateToolPermissionsRequest request) {
        accessService.requireAdmin(principal);
        requireSubjectType(request.subjectType());
        String subjectId = resolveSubjectId(request.subjectType(), request.subjectId());

        Map<String, UpdateToolPermissionsRequest.Item> deduped = new LinkedHashMap<>();
        Map<String, McpServer> servers = new LinkedHashMap<>();
        for (UpdateToolPermissionsRequest.Item item : request.items()) {
            McpServer server = servers.computeIfAbsent(item.serverId(), serverService::require);
            String toolName = StringUtils.hasText(item.toolName())
                    ? item.toolName().trim() : ToolPermission.ALL_TOOLS;
            if (!ToolPermission.ALL_TOOLS.equals(toolName)) {
                String prefix = server.getSlug() + ".";
                String bareName = toolName.startsWith(prefix) ? toolName.substring(prefix.length()) : toolName;
                boolean exists = serverService.catalogOf(server).stream()
                        .anyMatch(definition -> definition.toolName().equals(bareName));
                if (!exists) {
                    throw new BusinessException(ErrorCode.TOOL_NOT_FOUND, "工具不存在：" + toolName);
                }
                // 统一存全名，与 GET /tools 返回的 name 保持一致
                toolName = prefix + bareName;
            }
            deduped.put(item.serverId() + "|" + toolName,
                    new UpdateToolPermissionsRequest.Item(item.serverId(), toolName, item.allowed()));
        }

        permissionMapper.delete(Wrappers.<ToolPermission>lambdaQuery()
                .eq(ToolPermission::getSubjectType, request.subjectType())
                .eq(ToolPermission::getSubjectId, subjectId));
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        for (UpdateToolPermissionsRequest.Item item : deduped.values()) {
            ToolPermission permission = new ToolPermission();
            permission.setId(Ulid.generate());
            permission.setSubjectType(request.subjectType());
            permission.setSubjectId(subjectId);
            permission.setServerId(item.serverId());
            permission.setToolName(item.toolName());
            permission.setAllowed(item.allowed());
            permission.setCreatedBy(principal.userId());
            permission.setCreatedAt(now);
            permission.setUpdatedAt(now);
            permissionMapper.insert(permission);
        }
        auditLogService.record(principal.userId(), AuditLog.ACTION_PERMISSION_UPDATE, "tool_permission",
                subjectId,
                Map.of("subjectType", request.subjectType(), "updated", deduped.size()), true);
        log.info("工具授权更新 admin={} subject={}/{} updated={}",
                principal.userId(), request.subjectType(), subjectId, deduped.size());
        return new PermissionUpdateVO(deduped.size());
    }

    private void requireArguments(ToolDefinition definition, Map<String, Object> arguments) {
        Object required = definition.parameters() == null ? null : definition.parameters().get("required");
        if (!(required instanceof List<?> names)) {
            return;
        }
        for (Object name : names) {
            Object value = arguments.get(String.valueOf(name));
            if (value == null || (value instanceof String text && text.isBlank())) {
                throw new BusinessException(ErrorCode.TOOL_ARGS_INVALID, "缺少必填参数：" + name);
            }
        }
    }

    private Map<String, Object> mockResult(String bareName, Map<String, Object> arguments, McpServer server) {
        String name = bareName.toLowerCase();
        if (name.contains("weather")) {
            Map<String, Object> result = new LinkedHashMap<>();
            result.put("city", arguments.getOrDefault("city", ""));
            result.put("condition", "晴");
            result.put("tempC", 21);
            result.put("humidity", 46);
            result.put("source", server.getSlug());
            return result;
        }
        if (name.contains("forecast")) {
            Map<String, Object> result = new LinkedHashMap<>();
            result.put("city", arguments.getOrDefault("city", ""));
            result.put("days", List.of(
                    Map.of("date", "2026-10-29", "condition", "晴", "high", 23, "low", 12),
                    Map.of("date", "2026-10-30", "condition", "多云", "high", 21, "low", 11),
                    Map.of("date", "2026-10-31", "condition", "小雨", "high", 18, "low", 10)));
            return result;
        }
        if (name.contains("search")) {
            Map<String, Object> result = new LinkedHashMap<>();
            result.put("query", arguments.getOrDefault("query", ""));
            result.put("items", List.of(Map.of(
                    "title", "AgentHub 接入说明",
                    "url", "https://example.com/agenthub",
                    "snippet", "控制面与智能面通过内部接口协作，浏览器只访问 Java。")));
            return result;
        }
        if (name.equals("ping")) {
            return Map.of("ok", true, "slug", server.getSlug());
        }
        return Map.of("echo", arguments);
    }

    private List<ToolCallLogVO> toLogVos(List<ToolCallLog> rows) {
        if (rows.isEmpty()) {
            return List.of();
        }
        List<String> userIds = rows.stream().map(ToolCallLog::getUserId)
                .filter(StringUtils::hasText).distinct().toList();
        Map<String, String> names = userIds.isEmpty() ? Map.of()
                : userMapper.selectBatchIds(userIds).stream()
                .collect(Collectors.toMap(User::getId, User::getNickname, (a, b) -> a));
        return rows.stream().map(row -> new ToolCallLogVO(
                row.getId(), row.getTraceId(), row.getUserId(),
                names.getOrDefault(row.getUserId(), ""),
                row.getToolName(), row.getStatus(),
                row.getDurationMs() == null ? 0 : row.getDurationMs(),
                row.getArgsDigest(), row.getResultDigest(), toMillis(row.getCreatedAt()))).toList();
    }

    private Map<String, String> serverNames(List<ToolPermission> rows) {
        List<String> serverIds = rows.stream().map(ToolPermission::getServerId).distinct().toList();
        if (serverIds.isEmpty()) {
            return Map.of();
        }
        return serverMapper.selectBatchIds(serverIds).stream()
                .collect(Collectors.toMap(McpServer::getId, McpServer::getName, (a, b) -> a));
    }

    /**
     * 解析授权主体：角色支持传 ID 或 code（如 admin），用户仅支持 ID。
     */
    private String resolveSubjectId(String subjectType, String subjectId) {
        if (!ToolPermission.SUBJECT_ROLE.equals(subjectType)) {
            if (userMapper.selectById(subjectId) == null) {
                throw new BusinessException(ErrorCode.NOT_FOUND, "授权主体不存在");
            }
            return subjectId;
        }
        Role role = roleMapper.selectById(subjectId);
        if (role == null) {
            role = roleMapper.selectOne(Wrappers.<Role>lambdaQuery().eq(Role::getCode, subjectId));
        }
        if (role == null) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "授权主体不存在");
        }
        return role.getId();
    }

    private static void requireSubjectType(String subjectType) {
        if (!ToolPermission.SUBJECT_ROLE.equals(subjectType)
                && !ToolPermission.SUBJECT_USER.equals(subjectType)) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "subjectType 仅支持 role 或 user");
        }
    }

    private String digest(Object value) {
        try {
            String json = objectMapper.writeValueAsString(value);
            return json.length() <= DIGEST_MAX ? json : json.substring(0, DIGEST_MAX);
        } catch (Exception ex) {
            return "";
        }
    }

    private static String truncateDigest(String value) {
        if (value == null) {
            return "";
        }
        return value.length() <= DIGEST_MAX ? value : value.substring(0, DIGEST_MAX);
    }

    /**
     * 把智能面错误码映射回业务异常，未知编码统一按工具执行失败处理。
     */
    private static ErrorCode errorCodeOf(String code) {
        if (StringUtils.hasText(code)) {
            for (ErrorCode item : ErrorCode.values()) {
                if (String.valueOf(item.getCode()).equals(code)) {
                    return item;
                }
            }
        }
        return ErrorCode.TOOL_EXEC_FAILED;
    }

    private static LocalDateTime toUtc(Long millis) {
        return LocalDateTime.ofInstant(Instant.ofEpochMilli(millis), ZoneOffset.UTC);
    }

    private static long toMillis(LocalDateTime time) {
        return time == null ? 0L : time.toInstant(ZoneOffset.UTC).toEpochMilli();
    }
}
