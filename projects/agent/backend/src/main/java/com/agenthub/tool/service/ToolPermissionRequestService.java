package com.agenthub.tool.service;

import com.agenthub.auth.security.AuthPrincipal;
import com.agenthub.common.api.PageResult;
import com.agenthub.common.error.BusinessException;
import com.agenthub.common.error.ErrorCode;
import com.agenthub.common.util.Ulid;
import com.agenthub.notification.NotificationService;
import com.agenthub.notification.entity.Notification;
import com.agenthub.tool.dto.CreateToolPermissionRequest;
import com.agenthub.tool.dto.DecideToolPermissionRequest;
import com.agenthub.tool.entity.AuditLog;
import com.agenthub.tool.entity.McpServer;
import com.agenthub.tool.entity.ToolPermission;
import com.agenthub.tool.entity.ToolPermissionRequest;
import com.agenthub.tool.mapper.McpServerMapper;
import com.agenthub.tool.mapper.ToolPermissionMapper;
import com.agenthub.tool.mapper.ToolPermissionRequestMapper;
import com.agenthub.tool.vo.ToolPermissionRequestVO;
import com.agenthub.user.entity.User;
import com.agenthub.user.mapper.UserMapper;
import com.agenthub.user.service.UserService;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * 工具权限申请闭环：用户提交 → 站内通知管理员 → 审批写授权 → 通知申请人。
 *
 * <p>去重依赖 {@code active_key} 唯一键（pending 时为 user:server:tool），
 * 并发双审通过条件更新（{@code WHERE status='pending'}）防护。</p>
 */
@Service
public class ToolPermissionRequestService {

    private static final Logger log = LoggerFactory.getLogger(ToolPermissionRequestService.class);
    private static final int PAGE_SIZE_MAX = 100;

    private final ToolPermissionRequestMapper requestMapper;
    private final ToolPermissionMapper permissionMapper;
    private final McpServerMapper serverMapper;
    private final McpServerService serverService;
    private final ToolAccessService accessService;
    private final UserService userService;
    private final UserMapper userMapper;
    private final NotificationService notificationService;
    private final AuditLogService auditLogService;

    public ToolPermissionRequestService(ToolPermissionRequestMapper requestMapper,
                                        ToolPermissionMapper permissionMapper,
                                        McpServerMapper serverMapper,
                                        McpServerService serverService,
                                        ToolAccessService accessService,
                                        UserService userService,
                                        UserMapper userMapper,
                                        NotificationService notificationService,
                                        AuditLogService auditLogService) {
        this.requestMapper = requestMapper;
        this.permissionMapper = permissionMapper;
        this.serverMapper = serverMapper;
        this.serverService = serverService;
        this.accessService = accessService;
        this.userService = userService;
        this.userMapper = userMapper;
        this.notificationService = notificationService;
        this.auditLogService = auditLogService;
    }

    /**
     * 提交申请：校验目标工具存在且当前未授权，落库后通知全部管理员。
     */
    public ToolPermissionRequestVO create(AuthPrincipal principal, CreateToolPermissionRequest request) {
        McpServer server = serverService.require(request.serverId().trim());
        if (!Boolean.TRUE.equals(server.getEnabled())) {
            throw new BusinessException(ErrorCode.MCP_UNAVAILABLE, "服务已停用，无法申请");
        }
        String fullName = normalizeToolName(server, request.toolName().trim());

        if (accessService.isAuthorized(principal.userId(), principal.role(), server.getId(), fullName)) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "该工具已授权，无需申请");
        }

        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        ToolPermissionRequest entity = new ToolPermissionRequest();
        entity.setId(Ulid.generate());
        entity.setUserId(principal.userId());
        entity.setServerId(server.getId());
        entity.setToolName(fullName);
        entity.setReason(request.reason().trim());
        entity.setStatus(ToolPermissionRequest.STATUS_PENDING);
        entity.setActiveKey(principal.userId() + ":" + server.getId() + ":" + fullName);
        entity.setCreatedAt(now);
        try {
            requestMapper.insert(entity);
        } catch (DuplicateKeyException ex) {
            throw new BusinessException(ErrorCode.TOOL_PERMISSION_REQUEST_PENDING);
        }

        auditLogService.record(principal.userId(), AuditLog.ACTION_TOOL_REQUEST_CREATE,
                "tool_permission_request", entity.getId(),
                Map.of("toolName", fullName, "serverId", server.getId(), "reason", entity.getReason()), true);

        User applicant = userMapper.selectById(principal.userId());
        String applicantLabel = applicantLabel(applicant, principal.userId());
        for (String adminId : userService.adminUserIds()) {
            notificationService.notify(adminId, Notification.TYPE_TOOL, Notification.LEVEL_INFO,
                    "新工具权限申请",
                    applicantLabel + "申请使用工具「" + fullName + "」：" + entity.getReason()
                            + "，请前往工具中心处理。", "/tools");
        }
        log.info("工具权限申请提交 user={} tool={} server={}", principal.userId(), fullName, server.getId());
        return toVo(entity, server.getName(), applicant);
    }

    /**
     * 申请列表：管理员看全部（可按状态过滤），普通用户只看自己的。
     */
    public PageResult<ToolPermissionRequestVO> list(AuthPrincipal principal, String status,
                                                    int page, int size) {
        int currentPage = Math.max(1, page);
        int pageSize = Math.min(Math.max(1, size), PAGE_SIZE_MAX);
        boolean admin = accessService.isAdmin(principal.role());
        var query = Wrappers.<ToolPermissionRequest>lambdaQuery()
                .eq(!admin, ToolPermissionRequest::getUserId, principal.userId())
                .eq(StringUtils.hasText(status), ToolPermissionRequest::getStatus, status);
        long total = requestMapper.selectCount(query);
        List<ToolPermissionRequest> rows = requestMapper.selectList(query
                .orderByDesc(ToolPermissionRequest::getCreatedAt)
                .last("LIMIT " + pageSize + " OFFSET " + (long) (currentPage - 1) * pageSize));
        return new PageResult<>(toVos(rows), total, currentPage, pageSize);
    }

    /**
     * 审批：条件更新防并发双审；批准时幂等写入用户级授权（不整体替换）。
     */
    @Transactional
    public ToolPermissionRequestVO decide(AuthPrincipal principal, String requestId,
                                          DecideToolPermissionRequest request) {
        accessService.requireAdmin(principal);
        boolean approve = "approve".equals(request.action());
        if (!approve && !StringUtils.hasText(request.comment())) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "驳回申请需填写理由");
        }
        ToolPermissionRequest entity = requestMapper.selectById(requestId);
        if (entity == null) {
            throw new BusinessException(ErrorCode.TOOL_PERMISSION_REQUEST_NOT_FOUND);
        }
        McpServer server = serverMapper.selectById(entity.getServerId());
        if (server == null) {
            throw new BusinessException(ErrorCode.MCP_UNAVAILABLE, "目标服务已被删除，请驳回该申请");
        }

        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        int updated = requestMapper.update(null, Wrappers.<ToolPermissionRequest>lambdaUpdate()
                .set(ToolPermissionRequest::getStatus, approve
                        ? ToolPermissionRequest.STATUS_APPROVED : ToolPermissionRequest.STATUS_REJECTED)
                .set(ToolPermissionRequest::getActiveKey, null)
                .set(ToolPermissionRequest::getDecidedBy, principal.userId())
                .set(ToolPermissionRequest::getDecidedAt, now)
                .set(ToolPermissionRequest::getRejectReason, approve ? null : request.comment().trim())
                .eq(ToolPermissionRequest::getId, requestId)
                .eq(ToolPermissionRequest::getStatus, ToolPermissionRequest.STATUS_PENDING));
        if (updated == 0) {
            throw new BusinessException(ErrorCode.TOOL_PERMISSION_REQUEST_DECIDED);
        }

        if (approve) {
            grantUserPermission(entity, principal.userId(), now);
            notificationService.notify(entity.getUserId(), Notification.TYPE_TOOL, Notification.LEVEL_SUCCESS,
                    "工具权限已开通",
                    "管理员已批准你使用工具「" + entity.getToolName() + "」，可前往工具中心查看。",
                    "/tools");
        } else {
            notificationService.notify(entity.getUserId(), Notification.TYPE_TOOL, Notification.LEVEL_WARNING,
                    "工具权限申请被驳回",
                    "你对工具「" + entity.getToolName() + "」的申请被驳回：" + request.comment().trim(),
                    "/tools");
        }

        auditLogService.record(principal.userId(), AuditLog.ACTION_TOOL_REQUEST_DECIDE,
                "tool_permission_request", requestId,
                Map.of("action", request.action(), "toolName", entity.getToolName(),
                        "applicant", entity.getUserId(),
                        "comment", request.comment() == null ? "" : request.comment().trim()), true);
        log.info("工具权限申请审批 admin={} requestId={} action={}",
                principal.userId(), requestId, request.action());

        ToolPermissionRequest latest = requestMapper.selectById(requestId);
        User applicant = userMapper.selectById(entity.getUserId());
        return toVo(latest == null ? entity : latest, server.getName(), applicant);
    }

    /**
     * 幂等写入用户级授权：已有记录仅翻转 allowed，缺失时新增；
     * 绝不能复用 updatePermissions 的整体替换语义（会清掉该用户其他授权）。
     */
    private void grantUserPermission(ToolPermissionRequest entity, String approverId, LocalDateTime now) {
        ToolPermission existing = permissionMapper.selectOne(Wrappers.<ToolPermission>lambdaQuery()
                .eq(ToolPermission::getSubjectType, ToolPermission.SUBJECT_USER)
                .eq(ToolPermission::getSubjectId, entity.getUserId())
                .eq(ToolPermission::getServerId, entity.getServerId())
                .eq(ToolPermission::getToolName, entity.getToolName())
                .last("LIMIT 1"));
        if (existing == null) {
            ToolPermission permission = new ToolPermission();
            permission.setId(Ulid.generate());
            permission.setSubjectType(ToolPermission.SUBJECT_USER);
            permission.setSubjectId(entity.getUserId());
            permission.setServerId(entity.getServerId());
            permission.setToolName(entity.getToolName());
            permission.setAllowed(true);
            permission.setCreatedBy(approverId);
            permission.setCreatedAt(now);
            permission.setUpdatedAt(now);
            try {
                permissionMapper.insert(permission);
            } catch (DuplicateKeyException ex) {
                log.warn("授权记录已存在（并发写入）user={} tool={}", entity.getUserId(), entity.getToolName());
            }
        } else if (!Boolean.TRUE.equals(existing.getAllowed())) {
            existing.setAllowed(true);
            existing.setUpdatedAt(now);
            permissionMapper.updateById(existing);
        }
    }

    /**
     * 工具名归一化：兼容传裸名或全名，统一存 serverSlug.toolName，与 GET /tools 口径一致。
     */
    private String normalizeToolName(McpServer server, String toolName) {
        String prefix = server.getSlug() + ".";
        String bareName = toolName.startsWith(prefix) ? toolName.substring(prefix.length()) : toolName;
        boolean exists = serverService.catalogOf(server).stream()
                .anyMatch(definition -> definition.toolName().equals(bareName));
        if (!exists) {
            throw new BusinessException(ErrorCode.TOOL_NOT_FOUND, "工具不存在：" + toolName);
        }
        return prefix + bareName;
    }

    private List<ToolPermissionRequestVO> toVos(List<ToolPermissionRequest> rows) {
        if (rows.isEmpty()) {
            return List.of();
        }
        List<String> userIds = rows.stream().map(ToolPermissionRequest::getUserId)
                .filter(StringUtils::hasText).distinct().toList();
        Map<String, User> users = userIds.isEmpty() ? Map.of()
                : userMapper.selectBatchIds(userIds).stream()
                .collect(Collectors.toMap(User::getId, user -> user, (a, b) -> a));
        List<String> serverIds = rows.stream().map(ToolPermissionRequest::getServerId)
                .filter(StringUtils::hasText).distinct().toList();
        Map<String, String> serverNames = serverIds.isEmpty() ? Map.of()
                : serverMapper.selectBatchIds(serverIds).stream()
                .collect(Collectors.toMap(McpServer::getId, McpServer::getName, (a, b) -> a));
        return rows.stream()
                .map(row -> toVo(row, serverNames.getOrDefault(row.getServerId(), ""),
                        users.get(row.getUserId())))
                .toList();
    }

    private ToolPermissionRequestVO toVo(ToolPermissionRequest entity, String serverName, User user) {
        return new ToolPermissionRequestVO(
                entity.getId(), entity.getUserId(),
                user == null ? "" : user.getUsername(),
                user == null ? "" : user.getNickname(),
                entity.getServerId(), serverName == null ? "" : serverName,
                entity.getToolName(), entity.getReason(), entity.getStatus(),
                entity.getDecidedBy(),
                epoch(entity.getDecidedAt()),
                entity.getRejectReason(),
                epoch(entity.getCreatedAt()));
    }

    private static String applicantLabel(User user, String fallback) {
        if (user == null) {
            return fallback;
        }
        String nickname = StringUtils.hasText(user.getNickname()) ? user.getNickname() : user.getUsername();
        return nickname + "（" + user.getUsername() + "）";
    }

    private static Long epoch(LocalDateTime time) {
        return time == null ? null : time.toInstant(ZoneOffset.UTC).toEpochMilli();
    }
}
