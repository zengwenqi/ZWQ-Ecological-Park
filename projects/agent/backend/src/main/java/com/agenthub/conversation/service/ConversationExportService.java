package com.agenthub.conversation.service;

import com.agenthub.common.error.BusinessException;
import com.agenthub.common.error.ErrorCode;
import com.agenthub.conversation.vo.CitationVO;
import com.agenthub.conversation.vo.ConversationVO;
import com.agenthub.conversation.vo.MessageVO;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 会话导出，契约见 05 §12.2 C-10。
 *
 * <p>支持 Markdown 与 JSON 两种格式，内容取消息的当前版本与其引用，不含历史版本。</p>
 */
@Service
public class ConversationExportService {

    private static final DateTimeFormatter LOCAL_TIME =
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss").withZone(ZoneOffset.ofHours(8));

    private final ConversationService conversationService;
    private final MessageService messageService;
    private final ObjectMapper objectMapper;

    public ConversationExportService(ConversationService conversationService,
                                     MessageService messageService,
                                     ObjectMapper objectMapper) {
        this.conversationService = conversationService;
        this.messageService = messageService;
        this.objectMapper = objectMapper;
    }

    public ExportFile export(String userId, String conversationId, String format) {
        String normalized = format == null || format.isBlank()
                ? "md" : format.trim().toLowerCase(Locale.ROOT);
        ConversationVO conversation = conversationService.get(userId, conversationId);
        List<MessageVO> messages = messageService.exportAll(userId, conversationId);

        if ("json".equals(normalized)) {
            return new ExportFile("conversation-" + conversation.id() + ".json",
                    "application/json;charset=UTF-8", toJson(conversation, messages));
        }
        if ("md".equals(normalized) || "markdown".equals(normalized)) {
            return new ExportFile("conversation-" + conversation.id() + ".md",
                    "text/markdown;charset=UTF-8",
                    toMarkdown(conversation, messages).getBytes(StandardCharsets.UTF_8));
        }
        throw new BusinessException(ErrorCode.BAD_REQUEST, "导出格式仅支持 md、json");
    }

    private byte[] toJson(ConversationVO conversation, List<MessageVO> messages) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("conversation", conversation);
        payload.put("messages", messages);
        payload.put("exportedAt", Instant.now().toEpochMilli());
        try {
            return objectMapper.writeValueAsBytes(payload);
        } catch (JsonProcessingException ex) {
            throw new BusinessException(ErrorCode.INTERNAL_ERROR, "导出内容序列化失败");
        }
    }

    private String toMarkdown(ConversationVO conversation, List<MessageVO> messages) {
        StringBuilder builder = new StringBuilder();
        builder.append("# ").append(blankTo(conversation.title(), "未命名会话")).append("\n\n");
        builder.append("- 会话 ID：").append(conversation.id()).append('\n');
        builder.append("- 创建时间：").append(formatTime(conversation.createdAt())).append('\n');
        builder.append("- 消息数：").append(conversation.messageCount()).append('\n');
        builder.append("- 默认模式：").append(blankTo(conversation.defaultMode(), "auto")).append("\n\n");
        builder.append("---\n");

        for (MessageVO message : messages) {
            builder.append('\n');
            builder.append("## ").append("assistant".equals(message.role()) ? "助手" : "用户")
                    .append(" · ").append(formatTime(message.createdAt()))
                    .append("\n\n");
            builder.append(blankTo(message.content(), "（空消息）")).append("\n");

            if (message.citations() != null && !message.citations().isEmpty()) {
                builder.append("\n**引用**\n\n");
                for (CitationVO citation : message.citations()) {
                    builder.append(citation.index() + 1).append(". ")
                            .append(blankTo(citation.title(), "未命名文档"));
                    if (citation.page() != null) {
                        builder.append("，第 ").append(citation.page()).append(" 页");
                    }
                    if (citation.snippet() != null && !citation.snippet().isBlank()) {
                        builder.append("：").append(citation.snippet().replaceAll("\\s+", " ").trim());
                    }
                    builder.append('\n');
                }
            }
        }
        return builder.toString();
    }

    private static String blankTo(String value, String fallback) {
        return value == null || value.isBlank() ? fallback : value;
    }

    private static String formatTime(Long epochMillis) {
        return epochMillis == null ? "-" : LOCAL_TIME.format(Instant.ofEpochMilli(epochMillis));
    }

    /**
     * 导出文件载荷。
     */
    public record ExportFile(String filename, String contentType, byte[] content) {

        /** 供日志与测试展示，避免直接打印字节数组 */
        public String describe() {
            return filename + " (" + content.length + " bytes)";
        }
    }
}
