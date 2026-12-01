package com.agenthub.conversation.service;

import com.agenthub.common.api.PageResponse;
import com.agenthub.common.error.BusinessException;
import com.agenthub.common.error.ErrorCode;
import com.agenthub.common.util.CursorCodec;
import com.agenthub.common.util.Ulid;
import com.agenthub.conversation.entity.Citation;
import com.agenthub.conversation.entity.Conversation;
import com.agenthub.conversation.entity.Message;
import com.agenthub.conversation.entity.MessageVersion;
import com.agenthub.conversation.mapper.CitationMapper;
import com.agenthub.conversation.mapper.ConversationMapper;
import com.agenthub.conversation.mapper.MessageMapper;
import com.agenthub.conversation.mapper.MessageVersionMapper;
import com.agenthub.conversation.vo.CitationVO;
import com.agenthub.conversation.vo.FeedbackVO;
import com.agenthub.conversation.vo.MessageVO;
import com.agenthub.conversation.vo.MessageSearchHitVO;
import com.agenthub.conversation.vo.ToolCallVO;
import com.agenthub.conversation.vo.UsageVO;
import com.agenthub.conversation.vo.VersionBriefVO;
import com.agenthub.knowledge.entity.ChunkMeta;
import com.agenthub.knowledge.mapper.ChunkMetaMapper;
import com.agenthub.tool.entity.ToolCallLog;
import com.agenthub.tool.mapper.ToolCallLogMapper;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 消息读写，契约见 05 §12.2。
 *
 * <p>用户消息直接落库；助手消息先占位再在流结束后回填，事实来源是 {@code message_version}。</p>
 */
@Service
public class MessageService {

    private static final int PAGE_MAX = 50;

    private final MessageMapper messageMapper;
    private final MessageVersionMapper versionMapper;
    private final CitationMapper citationMapper;
    private final ConversationMapper conversationMapper;
    private final ConversationService conversationService;
    private final ChunkMetaMapper chunkMetaMapper;
    private final ToolCallLogMapper toolCallLogMapper;

    public MessageService(MessageMapper messageMapper,
                          MessageVersionMapper versionMapper,
                          CitationMapper citationMapper,
                          ConversationMapper conversationMapper,
                          ConversationService conversationService,
                          ChunkMetaMapper chunkMetaMapper,
                          ToolCallLogMapper toolCallLogMapper) {
        this.messageMapper = messageMapper;
        this.versionMapper = versionMapper;
        this.citationMapper = citationMapper;
        this.conversationMapper = conversationMapper;
        this.conversationService = conversationService;
        this.chunkMetaMapper = chunkMetaMapper;
        this.toolCallLogMapper = toolCallLogMapper;
    }

    public record Round(Message userMessage, Message assistantMessage) {
    }

    /** 消息与其所属会话，越权或不存在统一按 20013 处理 */
    public record OwnedMessage(Message message, Conversation conversation) {
    }

    public record FeedbackResult(String messageId, String versionId, int rating) {
    }

    /** 助手消息引用，随版本一起落库，供刷新后角标继续定位切片 */
    public record CitationRef(int idx,
                              String docId,
                              String chunkId,
                              String parentId,
                              String kbId,
                              String title,
                              Integer page,
                              double score,
                              String snippet) {
    }

    /**
     * 校验消息归属：消息丢给别的用户时按“消息不存在或无权访问”处理，避免探测会话是否存在。
     */
    public OwnedMessage requireOwned(String userId, String messageId) {
        Message message = messageMapper.selectById(messageId);
        if (message == null) {
            throw new BusinessException(ErrorCode.MESSAGE_NOT_FOUND);
        }
        Conversation conversation = conversationMapper.selectById(message.getConversationId());
        if (conversation == null || !userId.equals(conversation.getUserId())) {
            throw new BusinessException(ErrorCode.MESSAGE_NOT_FOUND);
        }
        return new OwnedMessage(message, conversation);
    }

    public Message requireMessage(String messageId) {
        Message message = messageMapper.selectById(messageId);
        if (message == null) {
            throw new BusinessException(ErrorCode.MESSAGE_NOT_FOUND);
        }
        return message;
    }

    /**
     * 重新生成前把助手消息置为排队中，清空上一次的错误码。
     */
    public void markPending(String messageId) {
        messageMapper.update(null, Wrappers.<Message>lambdaUpdate()
                .set(Message::getStatus, Message.STATUS_PENDING)
                .set(Message::getErrorCode, null)
                .set(Message::getUpdatedAt, LocalDateTime.now(ZoneOffset.UTC))
                .eq(Message::getId, messageId));
    }

    /**
     * 对助手消息的当前版本评价：1 赞、-1 踩、0 清除。
     */
    public FeedbackResult feedback(String userId, String messageId, int rating, String reason) {
        OwnedMessage owned = requireOwned(userId, messageId);
        Message message = owned.message();
        if (!Message.ROLE_ASSISTANT.equals(message.getRole())
                || !StringUtils.hasText(message.getCurrentVersionId())) {
            throw new BusinessException(ErrorCode.MESSAGE_STATE_INVALID);
        }
        int updated = versionMapper.update(null, Wrappers.<MessageVersion>lambdaUpdate()
                .set(MessageVersion::getFeedback, rating)
                .set(MessageVersion::getFeedbackReason, rating == 0 ? null : normalizeReason(reason))
                .eq(MessageVersion::getId, message.getCurrentVersionId()));
        if (updated == 0) {
            throw new BusinessException(ErrorCode.MESSAGE_VERSION_NOT_FOUND);
        }
        return new FeedbackResult(messageId, message.getCurrentVersionId(), rating);
    }

    /**
     * 版本列表：按版本号升序，{@code active} 标记当前生效版本；用户消息没有版本，返回空列表。
     */
    public List<VersionBriefVO> listVersions(String userId, String messageId) {
        OwnedMessage owned = requireOwned(userId, messageId);
        Message message = owned.message();
        if (!Message.ROLE_ASSISTANT.equals(message.getRole())) {
            return List.of();
        }
        return versionMapper.selectList(Wrappers.<MessageVersion>lambdaQuery()
                        .eq(MessageVersion::getMessageId, messageId)
                        .orderByAsc(MessageVersion::getVersionNo))
                .stream()
                .map(version -> new VersionBriefVO(
                        version.getId(),
                        defaultInt(version.getVersionNo()),
                        version.getId().equals(message.getCurrentVersionId()),
                        version.getModel(),
                        version.getRoute(),
                        version.getCreatedAt().toInstant(ZoneOffset.UTC).toEpochMilli(),
                        toFeedback(version)))
                .toList();
    }

    /**
     * 切换版本：把指定版本设为当前版本并同步正文，旧版本保留以便再次切换。
     *
     * <p>版本自带错误码时恢复为 {@code failed}，否则视为一次完整回答。</p>
     */
    @Transactional
    public MessageVO switchVersion(String userId, String messageId, String versionId) {
        OwnedMessage owned = requireOwned(userId, messageId);
        Message message = owned.message();
        if (!Message.ROLE_ASSISTANT.equals(message.getRole())) {
            throw new BusinessException(ErrorCode.MESSAGE_STATE_INVALID, "仅助手消息可切换版本");
        }
        if (Message.STATUS_PENDING.equals(message.getStatus())
                || Message.STATUS_STREAMING.equals(message.getStatus())) {
            throw new BusinessException(ErrorCode.MESSAGE_STATE_INVALID, "消息仍在生成中");
        }
        MessageVersion version = versionMapper.selectById(versionId);
        if (version == null || !messageId.equals(version.getMessageId())) {
            throw new BusinessException(ErrorCode.MESSAGE_VERSION_NOT_FOUND);
        }
        if (versionId.equals(message.getCurrentVersionId())) {
            return assemble(List.of(message)).get(0);
        }

        String status = StringUtils.hasText(version.getErrorCode())
                ? Message.STATUS_FAILED
                : Message.STATUS_COMPLETED;
        messageMapper.update(null, Wrappers.<Message>lambdaUpdate()
                .set(Message::getContent, version.getContent())
                .set(Message::getCurrentVersionId, versionId)
                .set(Message::getRoute, version.getRoute())
                .set(Message::getModel, version.getModel())
                .set(Message::getStatus, status)
                .set(Message::getErrorCode, version.getErrorCode())
                .set(Message::getUpdatedAt, LocalDateTime.now(ZoneOffset.UTC))
                .eq(Message::getId, messageId));

        message.setContent(version.getContent());
        message.setCurrentVersionId(versionId);
        message.setRoute(version.getRoute());
        message.setModel(version.getModel());
        message.setStatus(status);
        message.setErrorCode(version.getErrorCode());
        return assemble(List.of(message)).get(0);
    }

    /**
     * 历史消息：按时间升序返回最近 {@code limit} 条，{@code nextCursor} 用于向更早翻页。
     */
    public PageResponse<MessageVO> history(String userId, String conversationId, String cursor, int limit) {
        conversationService.requireOwned(userId, conversationId);
        int size = normalizeLimit(limit);

        LambdaQueryWrapper<Message> query = Wrappers.<Message>lambdaQuery()
                .eq(Message::getConversationId, conversationId);
        CursorCodec.Cursor position = CursorCodec.decode(cursor);
        if (position != null) {
            query.apply("(created_at < {0} OR (created_at = {0} AND id < {1}))",
                    position.toUtcLocalDateTime(), position.id());
        }
        query.last("ORDER BY created_at DESC, id DESC LIMIT " + (size + 1));

        List<Message> rows = messageMapper.selectList(query);
        boolean hasMore = rows.size() > size;
        List<Message> page = new ArrayList<>(hasMore ? rows.subList(0, size) : rows);
        String nextCursor = null;
        if (hasMore && !page.isEmpty()) {
            Message oldest = page.get(page.size() - 1);
            nextCursor = CursorCodec.encode("m", oldest.getCreatedAt(), oldest.getId());
        }
        Collections.reverse(page);

        List<MessageVO> items = assemble(page);
        return PageResponse.of(items, nextCursor);
    }

    /**
     * 取出会话全部消息（按时间升序），供导出使用，不分页。
     */
    public List<MessageVO> exportAll(String userId, String conversationId) {
        conversationService.requireOwned(userId, conversationId);
        List<Message> rows = messageMapper.selectList(Wrappers.<Message>lambdaQuery()
                .eq(Message::getConversationId, conversationId)
                .orderByAsc(Message::getCreatedAt)
                .orderByAsc(Message::getId));
        return assemble(rows);
    }

    /**
     * 创建一轮对话的两条消息，并同步会话的消息数与最近消息时间。
     *
     * <p>首轮提问时顺带把默认标题替换为问题摘要，用户手动改过标题则不覆盖。</p>
     */
    @Transactional
    public Round createRound(Conversation conversation, String userId, String content, List<String> kbIds) {
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);

        Message userMessage = new Message();
        userMessage.setId(Ulid.generate());
        userMessage.setConversationId(conversation.getId());
        userMessage.setUserId(userId);
        userMessage.setRole(Message.ROLE_USER);
        userMessage.setContent(content);
        userMessage.setStatus(Message.STATUS_COMPLETED);
        userMessage.setCreatedAt(now);
        userMessage.setUpdatedAt(now);
        userMessage.setDeleted(0);
        messageMapper.insert(userMessage);

        Message assistant = new Message();
        assistant.setId(Ulid.generate());
        assistant.setConversationId(conversation.getId());
        assistant.setUserId(userId);
        assistant.setRole(Message.ROLE_ASSISTANT);
        assistant.setContent("");
        assistant.setStatus(Message.STATUS_PENDING);
        assistant.setReplyTo(userMessage.getId());
        assistant.setCreatedAt(now);
        assistant.setUpdatedAt(now);
        assistant.setDeleted(0);
        messageMapper.insert(assistant);

        conversationMapper.update(null, Wrappers.<Conversation>lambdaUpdate()
                .setSql("message_count = message_count + 2")
                .set(Conversation::getLastMessageAt, now)
                .set(Conversation::getLastKbIds, kbIds,
                        "typeHandler=com.baomidou.mybatisplus.extension.handlers.JacksonTypeHandler")
                .set(Conversation::getUpdatedAt, now)
                .set(isDefaultTitle(conversation.getTitle()), Conversation::getTitle,
                        TitleSummarizer.summarize(content))
                .eq(Conversation::getId, conversation.getId()));
        return new Round(userMessage, assistant);
    }

    private boolean isDefaultTitle(String title) {
        return !StringUtils.hasText(title) || ConversationService.DEFAULT_TITLE.equals(title);
    }

    /**
     * 结束一轮生成：写入版本并回填助手消息。成功与失败路径共用，失败时保留已生成内容。
     */
    @Transactional
    public void finalizeAssistant(Message assistant,
                                  String content,
                                  String route,
                                  String model,
                                  int tokensIn,
                                  int tokensOut,
                                  int latencyMs,
                                  int firstTokenMs,
                                  String finishReason,
                                  String status,
                                  String errorCode,
                                  List<CitationRef> citations) {
        long existing = versionMapper.selectCount(Wrappers.<MessageVersion>lambdaQuery()
                .eq(MessageVersion::getMessageId, assistant.getId()));

        MessageVersion version = new MessageVersion();
        version.setId(Ulid.generate());
        version.setMessageId(assistant.getId());
        version.setVersionNo((int) existing + 1);
        version.setContent(content);
        version.setRoute(route);
        version.setModel(model);
        version.setPromptRef("");
        version.setTokensIn(tokensIn);
        version.setTokensOut(tokensOut);
        version.setLatencyMs(latencyMs);
        version.setFirstTokenMs(firstTokenMs);
        version.setFinishReason(finishReason);
        version.setErrorCode(errorCode);
        version.setFeedback(0);
        version.setCreatedAt(LocalDateTime.now(ZoneOffset.UTC));
        versionMapper.insert(version);

        insertCitations(assistant.getId(), version.getId(), citations);

        Message patch = new Message();
        patch.setId(assistant.getId());
        patch.setContent(content);
        patch.setStatus(status);
        patch.setCurrentVersionId(version.getId());
        patch.setRoute(route);
        patch.setModel(model);
        patch.setErrorCode(errorCode);
        patch.setUpdatedAt(LocalDateTime.now(ZoneOffset.UTC));
        messageMapper.updateById(patch);
    }

    /** 引用随版本落库，前端刷新历史时仍可通过 chunkId 定位切片 */
    private void insertCitations(String messageId, String versionId, List<CitationRef> citations) {
        if (citations == null || citations.isEmpty()) {
            return;
        }
        // 上游 citation 事件不含 kbId，按 chunkId 回查补齐（citation.kb_id 非空约束）
        List<String> missingKbChunkIds = citations.stream()
                .filter(ref -> !StringUtils.hasText(ref.kbId()))
                .map(CitationRef::chunkId)
                .filter(StringUtils::hasText)
                .distinct()
                .toList();
        Map<String, String> kbByChunk = missingKbChunkIds.isEmpty()
                ? Map.of()
                : chunkMetaMapper.selectList(Wrappers.<ChunkMeta>lambdaQuery()
                        .in(ChunkMeta::getChunkId, missingKbChunkIds))
                .stream()
                .collect(Collectors.toMap(ChunkMeta::getChunkId, ChunkMeta::getKbId, (a, b) -> a));

        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        for (CitationRef ref : citations) {
            Citation citation = new Citation();
            citation.setId(Ulid.generate());
            citation.setMessageId(messageId);
            citation.setMessageVersionId(versionId);
            citation.setIdx(ref.idx());
            citation.setDocId(ref.docId());
            citation.setChunkId(ref.chunkId());
            citation.setParentId(ref.parentId());
            citation.setKbId(StringUtils.hasText(ref.kbId())
                    ? ref.kbId() : kbByChunk.getOrDefault(ref.chunkId(), ""));
            citation.setTitle(ref.title());
            citation.setPage(ref.page());
            citation.setScore(java.math.BigDecimal.valueOf(ref.score()));
            citation.setSnippet(ref.snippet());
            citation.setCreatedAt(now);
            citationMapper.insert(citation);
        }
    }

    /**
     * 组装消息视图：批量查询版本与当前版本的引用，避免逐条查询。
     */
    private List<MessageVO> assemble(List<Message> messages) {
        if (messages.isEmpty()) {
            return List.of();
        }
        List<String> assistantIds = messages.stream()
                .filter(m -> Message.ROLE_ASSISTANT.equals(m.getRole()))
                .map(Message::getId)
                .toList();

        Map<String, List<MessageVersion>> versionsByMessage = assistantIds.isEmpty()
                ? Map.of()
                : versionMapper.selectList(Wrappers.<MessageVersion>lambdaQuery()
                        .in(MessageVersion::getMessageId, assistantIds)
                        .orderByAsc(MessageVersion::getVersionNo))
                .stream()
                .collect(Collectors.groupingBy(MessageVersion::getMessageId));

        List<String> activeVersionIds = messages.stream()
                .map(Message::getCurrentVersionId)
                .filter(StringUtils::hasText)
                .toList();
        Map<String, List<Citation>> citationsByVersion = activeVersionIds.isEmpty()
                ? Map.of()
                : citationMapper.selectList(Wrappers.<Citation>lambdaQuery()
                        .in(Citation::getMessageVersionId, activeVersionIds)
                        .orderByAsc(Citation::getIdx))
                .stream()
                .collect(Collectors.groupingBy(Citation::getMessageVersionId));

        // 助手消息附带工具调用记录，刷新/重进会话后工具时间线仍可回看
        Map<String, List<ToolCallLog>> toolsByMessage = assistantIds.isEmpty()
                ? Map.of()
                : toolCallLogMapper.selectList(Wrappers.<ToolCallLog>lambdaQuery()
                        .in(ToolCallLog::getMessageId, assistantIds)
                        .orderByAsc(ToolCallLog::getCreatedAt))
                .stream()
                .collect(Collectors.groupingBy(ToolCallLog::getMessageId));

        return messages.stream()
                .map(message -> {
                    String activeVersionId = message.getCurrentVersionId();
                    List<Citation> citations = StringUtils.hasText(activeVersionId)
                            ? citationsByVersion.getOrDefault(activeVersionId, List.of())
                            : List.of();
                    return toVo(message,
                            versionsByMessage.getOrDefault(message.getId(), List.of()),
                            citations,
                            toolsByMessage.getOrDefault(message.getId(), List.of()));
                })
                .toList();
    }

    /**
     * 会话内消息搜索：按正文包含关键词匹配，返回带上下文的片段供前端定位。
     */
    public List<MessageSearchHitVO> search(String userId, String conversationId, String keyword, int limit) {
        conversationService.requireOwned(userId, conversationId);
        String query = keyword == null ? "" : keyword.trim();
        if (query.isEmpty() || query.length() > 100) {
            throw new BusinessException(ErrorCode.TEXT_INVALID, "搜索关键词长度需在 1-100 之间");
        }
        int size = Math.min(Math.max(1, limit), PAGE_MAX);
        List<Message> rows = messageMapper.selectList(Wrappers.<Message>lambdaQuery()
                .eq(Message::getConversationId, conversationId)
                .like(Message::getContent, query)
                .orderByDesc(Message::getCreatedAt)
                .orderByDesc(Message::getId)
                .last("LIMIT " + size));
        return rows.stream()
                .map(message -> new MessageSearchHitVO(
                        message.getId(),
                        message.getRole(),
                        snippet(message.getContent(), query),
                        message.getCreatedAt() == null ? null
                                : message.getCreatedAt().toInstant(ZoneOffset.UTC).toEpochMilli()))
                .toList();
    }

    /** 把命中词前后的文本压缩成单行片段，过长时用省略号截断。 */
    private String snippet(String content, String keyword) {
        if (!StringUtils.hasText(content)) {
            return "";
        }
        String flat = content.replaceAll("\\s+", " ").trim();
        int index = flat.toLowerCase(Locale.ROOT).indexOf(keyword.toLowerCase(Locale.ROOT));
        if (index < 0) {
            return flat.length() <= 120 ? flat : flat.substring(0, 120) + "…";
        }
        int start = Math.max(0, index - 40);
        int end = Math.min(flat.length(), index + keyword.length() + 60);
        return (start > 0 ? "…" : "") + flat.substring(start, end) + (end < flat.length() ? "…" : "");
    }

    private MessageVO toVo(Message message, List<MessageVersion> versions, List<Citation> citations,
                           List<ToolCallLog> toolCalls) {
        MessageVersion active = versions.stream()
                .filter(v -> v.getId().equals(message.getCurrentVersionId()))
                .findFirst()
                .orElse(null);

        List<CitationVO> citationVos = citations.stream()
                .map(c -> new CitationVO(
                        c.getIdx() == null ? 0 : c.getIdx(),
                        c.getDocId(),
                        c.getChunkId(),
                        c.getParentId(),
                        c.getTitle(),
                        c.getPage(),
                        c.getScore() == null ? 0 : c.getScore().doubleValue(),
                        c.getSnippet(),
                        null))
                .toList();

        List<VersionBriefVO> versionVos = versions.stream()
                .map(v -> new VersionBriefVO(
                        v.getId(),
                        v.getVersionNo() == null ? 1 : v.getVersionNo(),
                        v.getId().equals(message.getCurrentVersionId()),
                        v.getModel(),
                        v.getRoute(),
                        v.getCreatedAt().toInstant(ZoneOffset.UTC).toEpochMilli(),
                        toFeedback(v)))
                .toList();

        UsageVO usage = active == null
                ? null
                : new UsageVO(defaultInt(active.getTokensIn()), defaultInt(active.getTokensOut()));

        List<ToolCallVO> toolVos = toolCalls.stream()
                .map(t -> new ToolCallVO(
                        t.getCallId(),
                        t.getToolName(),
                        "",
                        t.getStatus(),
                        t.getDurationMs(),
                        t.getResultDigest(),
                        t.getErrorCode(),
                        t.getCreatedAt() == null ? 0
                                : t.getCreatedAt().toInstant(ZoneOffset.UTC).toEpochMilli()))
                .toList();

        return new MessageVO(
                message.getId(),
                message.getConversationId(),
                message.getRole(),
                message.getContent(),
                message.getStatus(),
                message.getRoute(),
                message.getModel(),
                message.getReplyTo(),
                citationVos,
                versionVos,
                usage,
                active == null ? null : active.getLatencyMs(),
                active == null ? null : active.getFirstTokenMs(),
                active == null ? null : active.getFinishReason(),
                message.getErrorCode(),
                active == null ? null : toFeedback(active),
                toolVos,
                message.getCreatedAt().toInstant(ZoneOffset.UTC).toEpochMilli());
    }

    private String normalizeReason(String reason) {
        if (!StringUtils.hasText(reason)) {
            return null;
        }
        return reason.trim();
    }

    private FeedbackVO toFeedback(MessageVersion version) {
        int rating = version.getFeedback() == null ? 0 : version.getFeedback();
        return rating == 0 ? null : new FeedbackVO(rating, version.getFeedbackReason());
    }

    private int defaultInt(Integer value) {
        return value == null ? 0 : value;
    }

    private int normalizeLimit(int limit) {
        if (limit < 1 || limit > PAGE_MAX) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "limit 需在 1-50 之间");
        }
        return limit;
    }
}
