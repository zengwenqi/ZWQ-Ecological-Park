package com.agenthub.export;

import com.agenthub.conversation.entity.Conversation;
import com.agenthub.conversation.entity.Message;
import com.agenthub.conversation.mapper.ConversationMapper;
import com.agenthub.conversation.mapper.MessageMapper;
import com.agenthub.usage.entity.UsageDaily;
import com.agenthub.usage.mapper.UsageDailyMapper;
import com.agenthub.common.error.BusinessException;
import com.agenthub.common.error.ErrorCode;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * 导出中心：会话清单、消息明细与用量明细的导出，支持时间范围过滤，契约见 05 §12.14。
 *
 * <p>CSV 使用 UTF-8 BOM，字段按 RFC 4180 转义；JSON 为 UTF-8 数组。</p>
 */
@Service
public class ExportService {

    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("yyyy-MM-dd");
    private static final ZoneOffset EAST8 = ZoneOffset.ofHours(8);
    private static final int USAGE_DAYS = 30;
    /** 单次导出上限，避免大账号全量拉取拖垮接口 */
    private static final int EXPORT_LIMIT = 20000;

    private final ConversationMapper conversationMapper;
    private final MessageMapper messageMapper;
    private final UsageDailyMapper usageDailyMapper;
    private final ObjectMapper objectMapper;

    public ExportService(ConversationMapper conversationMapper,
                         MessageMapper messageMapper,
                         UsageDailyMapper usageDailyMapper,
                         ObjectMapper objectMapper) {
        this.conversationMapper = conversationMapper;
        this.messageMapper = messageMapper;
        this.usageDailyMapper = usageDailyMapper;
        this.objectMapper = objectMapper;
    }

    public ExportFile conversations(String userId, Long from, Long to, String format) {
        var query = Wrappers.<Conversation>lambdaQuery()
                .eq(Conversation::getUserId, userId)
                .ge(from != null, Conversation::getUpdatedAt, from == null ? null : utcOf(from))
                .le(to != null, Conversation::getUpdatedAt, to == null ? null : utcOf(to))
                .orderByDesc(Conversation::getUpdatedAt)
                .last("LIMIT " + EXPORT_LIMIT);
        List<Conversation> conversations = conversationMapper.selectList(query);
        boolean json = isJson(format);
        byte[] content;
        if (json) {
            List<Map<String, Object>> rows = new ArrayList<>();
            for (Conversation conversation : conversations) {
                Map<String, Object> row = new LinkedHashMap<>();
                row.put("id", conversation.getId());
                row.put("title", conversation.getTitle());
                row.put("pinned", Boolean.TRUE.equals(conversation.getPinned()));
                row.put("messageCount", conversation.getMessageCount());
                row.put("defaultMode", conversation.getDefaultMode());
                row.put("lastMessageAt", epoch(conversation.getLastMessageAt()));
                row.put("createdAt", epoch(conversation.getCreatedAt()));
                row.put("updatedAt", epoch(conversation.getUpdatedAt()));
                rows.add(row);
            }
            content = toJson(rows);
        } else {
            StringBuilder builder = new StringBuilder(bom());
            builder.append("id,title,pinned,messageCount,defaultMode,lastMessageAt,createdAt,updatedAt")
                    .append("\r\n");
            for (Conversation conversation : conversations) {
                builder.append(csv(conversation.getId())).append(',')
                        .append(csv(conversation.getTitle())).append(',')
                        .append(Boolean.TRUE.equals(conversation.getPinned())).append(',')
                        .append(conversation.getMessageCount() == null ? 0 : conversation.getMessageCount()).append(',')
                        .append(csv(conversation.getDefaultMode())).append(',')
                        .append(csv(time(conversation.getLastMessageAt()))).append(',')
                        .append(csv(time(conversation.getCreatedAt()))).append(',')
                        .append(csv(time(conversation.getUpdatedAt())))
                        .append("\r\n");
            }
            content = builder.toString().getBytes(StandardCharsets.UTF_8);
        }
        String suffix = json ? "json" : "csv";
        return new ExportFile("conversations-" + LocalDate.now(EAST8).format(DAY) + "." + suffix,
                json ? "application/json;charset=UTF-8" : "text/csv;charset=UTF-8", content);
    }

    /**
     * 消息明细：按用户维度导出全部消息正文，附带所属会话标题便于阅读。
     */
    public ExportFile messages(String userId, Long from, Long to, String format) {
        var query = Wrappers.<Message>lambdaQuery()
                .eq(Message::getUserId, userId)
                .ge(from != null, Message::getCreatedAt, from == null ? null : utcOf(from))
                .le(to != null, Message::getCreatedAt, to == null ? null : utcOf(to))
                .orderByDesc(Message::getCreatedAt)
                .last("LIMIT " + EXPORT_LIMIT);
        List<Message> messages = messageMapper.selectList(query);
        List<String> conversationIds = messages.stream()
                .map(Message::getConversationId)
                .filter(StringUtils::hasText)
                .distinct()
                .toList();
        Map<String, String> titles = conversationIds.isEmpty() ? Map.of()
                : conversationMapper.selectBatchIds(conversationIds).stream()
                .collect(Collectors.toMap(Conversation::getId,
                        item -> item.getTitle() == null ? "" : item.getTitle(), (a, b) -> a));

        boolean json = isJson(format);
        byte[] content;
        if (json) {
            List<Map<String, Object>> rows = new ArrayList<>();
            for (Message message : messages) {
                Map<String, Object> row = new LinkedHashMap<>();
                row.put("messageId", message.getId());
                row.put("conversationId", message.getConversationId());
                row.put("conversationTitle", titles.getOrDefault(message.getConversationId(), ""));
                row.put("role", message.getRole());
                row.put("status", message.getStatus());
                row.put("route", message.getRoute());
                row.put("model", message.getModel());
                row.put("content", message.getContent());
                row.put("createdAt", epoch(message.getCreatedAt()));
                rows.add(row);
            }
            content = toJson(rows);
        } else {
            StringBuilder builder = new StringBuilder(bom());
            builder.append("messageId,conversationId,conversationTitle,role,status,route,model,content,createdAt")
                    .append("\r\n");
            for (Message message : messages) {
                builder.append(csv(message.getId())).append(',')
                        .append(csv(message.getConversationId())).append(',')
                        .append(csv(titles.getOrDefault(message.getConversationId(), ""))).append(',')
                        .append(csv(message.getRole())).append(',')
                        .append(csv(message.getStatus())).append(',')
                        .append(csv(message.getRoute())).append(',')
                        .append(csv(message.getModel())).append(',')
                        .append(csv(message.getContent())).append(',')
                        .append(csv(time(message.getCreatedAt())))
                        .append("\r\n");
            }
            content = builder.toString().getBytes(StandardCharsets.UTF_8);
        }
        String suffix = json ? "json" : "csv";
        return new ExportFile("messages-" + LocalDate.now(EAST8).format(DAY) + "." + suffix,
                json ? "application/json;charset=UTF-8" : "text/csv;charset=UTF-8", content);
    }

    public ExportFile usage(String userId, Long from, Long to, String format) {
        LocalDate endDate = to == null ? LocalDate.now(EAST8) : east8DateOf(to);
        LocalDate startDate = from == null ? endDate.minusDays(USAGE_DAYS - 1L) : east8DateOf(from);
        if (startDate.isAfter(endDate)) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "开始日期不能晚于结束日期");
        }
        List<UsageDaily> rows = usageDailyMapper.selectList(Wrappers.<UsageDaily>lambdaQuery()
                .eq(UsageDaily::getUserId, userId)
                .between(UsageDaily::getStatDate, startDate, endDate)
                .orderByDesc(UsageDaily::getStatDate));
        boolean json = isJson(format);
        byte[] content;
        if (json) {
            List<Map<String, Object>> items = new ArrayList<>();
            for (UsageDaily row : rows) {
                Map<String, Object> item = new LinkedHashMap<>();
                item.put("date", row.getStatDate() == null ? null : row.getStatDate().toString());
                item.put("route", row.getRoute());
                item.put("model", row.getModel());
                item.put("requests", row.getRequestCount());
                item.put("success", row.getSuccessCount());
                item.put("inputTokens", row.getInputTokens());
                item.put("outputTokens", row.getOutputTokens());
                item.put("cost", row.getCostAmount());
                items.add(item);
            }
            content = toJson(items);
        } else {
            StringBuilder builder = new StringBuilder(bom());
            builder.append("date,route,model,requests,success,inputTokens,outputTokens,cost\r\n");
            for (UsageDaily row : rows) {
                builder.append(csv(row.getStatDate() == null ? "" : row.getStatDate().toString())).append(',')
                        .append(csv(row.getRoute())).append(',')
                        .append(csv(row.getModel())).append(',')
                        .append(row.getRequestCount() == null ? 0 : row.getRequestCount()).append(',')
                        .append(row.getSuccessCount() == null ? 0 : row.getSuccessCount()).append(',')
                        .append(row.getInputTokens() == null ? 0 : row.getInputTokens()).append(',')
                        .append(row.getOutputTokens() == null ? 0 : row.getOutputTokens()).append(',')
                        .append(row.getCostAmount() == null ? "0" : row.getCostAmount())
                        .append("\r\n");
            }
            content = builder.toString().getBytes(StandardCharsets.UTF_8);
        }
        String suffix = json ? "json" : "csv";
        return new ExportFile("usage-" + endDate.format(DAY) + "." + suffix,
                json ? "application/json;charset=UTF-8" : "text/csv;charset=UTF-8", content);
    }

    private LocalDateTime utcOf(Long epochMillis) {
        return LocalDateTime.ofInstant(Instant.ofEpochMilli(epochMillis), ZoneOffset.UTC);
    }

    private LocalDate east8DateOf(Long epochMillis) {
        return Instant.ofEpochMilli(epochMillis).atZone(EAST8).toLocalDate();
    }

    private boolean isJson(String format) {
        if (format == null || format.isBlank()) {
            return false;
        }
        String value = format.trim().toLowerCase(java.util.Locale.ROOT);
        if ("json".equals(value)) {
            return true;
        }
        if ("csv".equals(value)) {
            return false;
        }
        throw new BusinessException(ErrorCode.BAD_REQUEST, "format 仅支持 csv、json");
    }

    private byte[] toJson(Object value) {
        try {
            return objectMapper.writeValueAsBytes(value);
        } catch (JsonProcessingException ex) {
            throw new BusinessException(ErrorCode.INTERNAL_ERROR);
        }
    }

    private String bom() {
        return "\uFEFF";
    }

    static String csv(String value) {
        if (value == null) {
            return "";
        }
        if (value.indexOf(',') < 0 && value.indexOf('"') < 0
                && value.indexOf('\n') < 0 && value.indexOf('\r') < 0) {
            return value;
        }
        return '"' + value.replace("\"", "\"\"") + '"';
    }

    private String time(LocalDateTime value) {
        return value == null ? "" : TIME.format(value.atOffset(ZoneOffset.UTC).withOffsetSameInstant(EAST8));
    }

    private Long epoch(LocalDateTime value) {
        return value == null ? null : value.toInstant(ZoneOffset.UTC).toEpochMilli();
    }

    /**
     * 导出文件载体，由控制器负责写出 Content-Disposition。
     */
    public record ExportFile(String filename, String contentType, byte[] content) {
    }
}
