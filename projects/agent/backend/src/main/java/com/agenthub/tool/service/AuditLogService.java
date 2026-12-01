package com.agenthub.tool.service;

import com.agenthub.common.api.PageResult;
import com.agenthub.common.api.Result;
import com.agenthub.common.util.Ulid;
import com.agenthub.tool.entity.AuditLog;
import com.agenthub.tool.mapper.AuditLogMapper;
import com.agenthub.tool.vo.AuditLogVO;
import com.agenthub.user.entity.User;
import com.agenthub.user.mapper.UserMapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * 审计日志写入与检索，契约见 05 §4.4 与 §12.9 AD-03。
 *
 * <p>写入失败只记录日志，不影响主流程；详情只保存脱敏后的摘要。</p>
 */
@Service
public class AuditLogService {

    private static final Logger log = LoggerFactory.getLogger(AuditLogService.class);
    private static final int PAGE_SIZE_MAX = 100;
    /** 单次导出上限，避免大表全量拉取 */
    private static final int EXPORT_LIMIT = 10000;
    private static final DateTimeFormatter TIME_FORMAT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    /** 管理端「操作留痕」按动作前缀归类，前端 tab 与本表一一对应 */
    public static final Map<String, List<String>> CATEGORY_PREFIXES = Map.of(
            "approval", List.of("tool.permission.request.", "tool.template.review", "tool.template.submit"),
            "tool", List.of("tool.call", "tool.permission.update", "tool.server.",
                    "tool.template.create", "tool.template.update", "tool.template.publish",
                    "tool.template.install", "tool.template.uninstall", "tool.template.upgrade"),
            "knowledge", List.of("kb.", "doc."),
            "account", List.of("auth.", "admin.user.", "admin.prompt.", "admin.model.", "model."),
            "workflow", List.of("workflow."));

    private final AuditLogMapper auditLogMapper;
    private final UserMapper userMapper;
    private final ObjectMapper objectMapper;

    public AuditLogService(AuditLogMapper auditLogMapper, UserMapper userMapper, ObjectMapper objectMapper) {
        this.auditLogMapper = auditLogMapper;
        this.userMapper = userMapper;
        this.objectMapper = objectMapper;
    }

    public void record(String userId,
                       String action,
                       String resourceType,
                       String resourceId,
                       Map<String, Object> detail,
                       boolean success) {
        try {
            AuditLog entry = new AuditLog();
            entry.setId(Ulid.generate());
            String traceId = MDC.get(Result.TRACE_ID_MDC_KEY);
            entry.setTraceId(traceId == null ? Ulid.generate() : truncate(traceId, 32));
            entry.setUserId(userId);
            entry.setAction(action);
            entry.setResourceType(resourceType == null ? "" : truncate(resourceType, 32));
            entry.setResourceId(resourceId == null ? "" : truncate(resourceId, 64));
            entry.setDetailJson(detail);
            entry.setIp(clientIp());
            entry.setResult(success ? AuditLog.RESULT_SUCCESS : AuditLog.RESULT_FAILED);
            entry.setCreatedAt(LocalDateTime.now(ZoneOffset.UTC));
            auditLogMapper.insert(entry);
        } catch (RuntimeException ex) {
            log.warn("审计写入失败 action={} resource={}", action, resourceId, ex);
        }
    }

    public PageResult<AuditLogVO> list(String userId,
                                       String action,
                                       String result,
                                       String category,
                                       Long from,
                                       Long to,
                                       int page,
                                       int size) {
        int currentPage = Math.max(1, page);
        int pageSize = Math.min(Math.max(1, size), PAGE_SIZE_MAX);
        var query = filter(userId, action, result, category, from, to);
        long total = auditLogMapper.selectCount(query);
        List<AuditLog> rows = auditLogMapper.selectList(query
                .orderByDesc(AuditLog::getCreatedAt)
                .last("LIMIT " + pageSize + " OFFSET " + (long) (currentPage - 1) * pageSize));
        return new PageResult<>(toVos(rows), total, currentPage, pageSize);
    }

    /**
     * 导出审计日志，保持 AD-03 的筛选条件；JSON 为默认格式，CSV 便于表格查看。
     */
    public ExportFile export(String userId,
                             String action,
                             String result,
                             String category,
                             Long from,
                             Long to,
                             String format) {
        List<AuditLogVO> rows = toVos(auditLogMapper.selectList(filter(userId, action, result, category, from, to)
                .orderByDesc(AuditLog::getCreatedAt)
                .last("LIMIT " + EXPORT_LIMIT)));
        String type = StringUtils.hasText(format) ? format.trim().toLowerCase() : "json";
        if ("csv".equals(type)) {
            return new ExportFile("audit-logs.csv", "text/csv;charset=UTF-8", toCsv(rows));
        }
        try {
            return new ExportFile("audit-logs.json", "application/json;charset=UTF-8",
                    objectMapper.writeValueAsBytes(rows));
        } catch (com.fasterxml.jackson.core.JsonProcessingException ex) {
            throw new IllegalStateException("审计日志序列化失败", ex);
        }
    }

    private com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper<AuditLog> filter(
            String userId, String action, String result, String category, Long from, Long to) {
        var query = Wrappers.<AuditLog>lambdaQuery()
                .eq(StringUtils.hasText(userId), AuditLog::getUserId, userId)
                .eq(StringUtils.hasText(action), AuditLog::getAction, action)
                .eq(StringUtils.hasText(result), AuditLog::getResult, result);
        if (StringUtils.hasText(category) && !"all".equals(category)) {
            List<String> prefixes = CATEGORY_PREFIXES.get(category);
            if (prefixes != null) {
                query.and(w -> {
                    for (int i = 0; i < prefixes.size(); i++) {
                        if (i > 0) {
                            w.or();
                        }
                        w.likeRight(AuditLog::getAction, prefixes.get(i));
                    }
                });
            } else if ("other".equals(category)) {
                // 其它 = 不落在任何已归类前缀内的动作
                query.and(w -> CATEGORY_PREFIXES.values().stream()
                        .flatMap(List::stream)
                        .forEach(prefix -> w.notLikeRight(AuditLog::getAction, prefix)));
            }
        }
        if (from != null) {
            query.ge(AuditLog::getCreatedAt, toUtc(from));
        }
        if (to != null) {
            query.le(AuditLog::getCreatedAt, toUtc(to));
        }
        return query;
    }

    private byte[] toCsv(List<AuditLogVO> rows) {
        StringBuilder builder = new StringBuilder("\uFEFF");
        builder.append("time,traceId,userId,userName,action,resourceType,resourceId,result,ip,detail\n");
        for (AuditLogVO row : rows) {
            builder.append(csv(row.createdAt() == 0 ? "" : TIME_FORMAT.format(
                            LocalDateTime.ofInstant(Instant.ofEpochMilli(row.createdAt()), ZoneOffset.UTC))))
                    .append(',').append(csv(row.traceId()))
                    .append(',').append(csv(row.userId()))
                    .append(',').append(csv(row.userName()))
                    .append(',').append(csv(row.action()))
                    .append(',').append(csv(row.resourceType()))
                    .append(',').append(csv(row.resourceId()))
                    .append(',').append(csv(row.result()))
                    .append(',').append(csv(row.ip()))
                    .append(',').append(csv(detailText(row.detail())))
                    .append('\n');
        }
        return builder.toString().getBytes(StandardCharsets.UTF_8);
    }

    private String detailText(Map<String, Object> detail) {
        if (detail == null || detail.isEmpty()) {
            return "";
        }
        try {
            return objectMapper.writeValueAsString(detail);
        } catch (com.fasterxml.jackson.core.JsonProcessingException ex) {
            return "";
        }
    }

    private static String csv(String value) {
        if (value == null) {
            return "";
        }
        boolean quoted = value.contains(",") || value.contains("\"")
                || value.contains("\n") || value.contains("\r");
        String escaped = value.replace("\"", "\"\"");
        return quoted ? "\"" + escaped + "\"" : escaped;
    }

    private List<AuditLogVO> toVos(List<AuditLog> rows) {
        if (rows.isEmpty()) {
            return List.of();
        }
        List<String> userIds = rows.stream().map(AuditLog::getUserId)
                .filter(StringUtils::hasText).distinct().toList();
        Map<String, String> names = userIds.isEmpty() ? Map.of()
                : userMapper.selectBatchIds(userIds).stream()
                .collect(Collectors.toMap(User::getId, User::getNickname, (a, b) -> a));
        return rows.stream().map(row -> new AuditLogVO(
                row.getId(), row.getTraceId(), row.getUserId(),
                row.getUserId() == null ? "" : names.getOrDefault(row.getUserId(), ""),
                row.getAction(), row.getResourceType(), row.getResourceId(), row.getDetailJson(),
                row.getIp(), row.getResult(), toMillis(row.getCreatedAt()))).toList();
    }

    private static LocalDateTime toUtc(Long millis) {
        return LocalDateTime.ofInstant(Instant.ofEpochMilli(millis), ZoneOffset.UTC);
    }

    private static long toMillis(LocalDateTime time) {
        return time == null ? 0L : time.toInstant(ZoneOffset.UTC).toEpochMilli();
    }

    private static String clientIp() {
        try {
            if (!(RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes attributes)) {
                return "";
            }
            HttpServletRequest request = attributes.getRequest();
            String forwarded = request.getHeader("X-Forwarded-For");
            String ip = StringUtils.hasText(forwarded) ? forwarded.split(",")[0].trim() : request.getRemoteAddr();
            return ip == null ? "" : truncate(ip, 45);
        } catch (RuntimeException ex) {
            return "";
        }
    }

    private static String truncate(String value, int max) {
        return value.length() <= max ? value : value.substring(0, max);
    }

    /**
     * 导出文件内容与元信息。
     */
    public record ExportFile(String filename, String contentType, byte[] content) {
    }
}
