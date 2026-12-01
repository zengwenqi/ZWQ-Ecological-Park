package com.agenthub.conversation.service;

import com.agenthub.common.api.PageResponse;
import com.agenthub.common.error.BusinessException;
import com.agenthub.common.error.ErrorCode;
import com.agenthub.common.util.CursorCodec;
import com.agenthub.common.util.Ulid;
import com.agenthub.conversation.dto.BatchConversationRequest;
import com.agenthub.conversation.dto.CreateConversationRequest;
import com.agenthub.conversation.dto.UpdateConversationRequest;
import com.agenthub.conversation.entity.Conversation;
import com.agenthub.conversation.entity.Message;
import com.agenthub.conversation.mapper.ConversationMapper;
import com.agenthub.conversation.mapper.MessageMapper;
import com.agenthub.conversation.vo.ConversationVO;
import com.agenthub.model.service.ModelConfigService;
import com.agenthub.user.entity.User;
import com.agenthub.user.service.ProfilePolicy;
import com.agenthub.user.service.UserService;
import com.agenthub.workspace.entity.WorkspaceNode;
import com.agenthub.workspace.service.WorkspaceService;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;

/**
 * 会话增删改查，契约见 05 §12.2。
 *
 * <p>所有读写都带 {@code user_id} 条件，越权与已删除统一返回 20004，避免暴露会话是否存在。</p>
 */
@Service
public class ConversationService {

    public static final String DEFAULT_TITLE = "新对话";
    public static final String SORT_RECENT = "recent";
    public static final String SORT_CREATED = "created";
    public static final String SORT_MESSAGES = "messages";
    private static final int TITLE_MAX = 200;
    private static final int PAGE_MAX = 50;

    private final ConversationMapper conversationMapper;
    private final MessageMapper messageMapper;
    private final UserService userService;
    private final ModelConfigService modelConfigService;
    private final WorkspaceService workspaceService;

    public ConversationService(ConversationMapper conversationMapper,
                               MessageMapper messageMapper,
                               UserService userService,
                               ModelConfigService modelConfigService,
                               WorkspaceService workspaceService) {
        this.conversationMapper = conversationMapper;
        this.messageMapper = messageMapper;
        this.userService = userService;
        this.modelConfigService = modelConfigService;
        this.workspaceService = workspaceService;
    }

    /**
     * 会话列表：置顶优先，{@code sort=recent} 按最近消息时间、{@code created} 按创建时间、
     * {@code messages} 按消息量倒序；{@code tag} 可选，按标签精确过滤。
     *
     * <p>游标键前缀绑定排序维度，跨排序的旧游标会被忽略，避免混用导致跳行。</p>
     */
    public PageResponse<ConversationVO> list(String userId, String keyword, Boolean pinned, Boolean archived,
                                             String sort, String tag, String cursor, int limit) {
        int size = normalizeLimit(limit);
        String sortKey = normalizeSort(sort);
        boolean byCreated = SORT_CREATED.equals(sortKey);
        boolean byMessages = SORT_MESSAGES.equals(sortKey);
        String timeColumn = byCreated ? "created_at" : "COALESCE(last_message_at, created_at)";
        String countColumn = "COALESCE(message_count, 0)";

        LambdaQueryWrapper<Conversation> query = Wrappers.<Conversation>lambdaQuery()
                .eq(Conversation::getUserId, userId)
                .eq(Conversation::getArchived, Boolean.TRUE.equals(archived) ? 1 : 0);

        if (pinned != null) {
            query.eq(Conversation::getPinned, pinned);
        }
        if (StringUtils.hasText(keyword)) {
            String trimmed = keyword.trim();
            if (trimmed.length() > 50) {
                throw new BusinessException(ErrorCode.BAD_REQUEST, "keyword 不能超过 50 个字符");
            }
            String prefix = escapeLike(trimmed);
            query.apply("title LIKE {0}", prefix + "%");
        }
        if (StringUtils.hasText(tag)) {
            String trimmed = tag.trim();
            if (trimmed.length() > 12) {
                throw new BusinessException(ErrorCode.BAD_REQUEST, "tag 不能超过 12 个字符");
            }
            query.apply("FIND_IN_SET({0}, tags)", trimmed);
        }
        CursorCodec.Cursor position = CursorCodec.decode(cursor);
        if (position != null && !position.key().startsWith(cursorPrefix(sortKey))) {
            position = null;
        }
        if (position != null) {
            if (byMessages) {
                long count = position.timestampMillis();
                query.apply("(pinned < {0} OR (pinned = {0} AND ("
                                + countColumn + " < {1} OR (" + countColumn + " = {1} AND id < {2}))))",
                        position.flag(), count, position.id());
            } else {
                LocalDateTime sortAt = position.toUtcLocalDateTime();
                query.apply("(pinned < {0} OR (pinned = {0} AND "
                                + "(" + timeColumn + " < {1} "
                                + "OR (" + timeColumn + " = {1} AND id < {2}))))",
                        position.flag(), sortAt, position.id());
            }
        }

        String order = byMessages
                ? "ORDER BY pinned DESC, " + countColumn + " DESC, id DESC"
                : "ORDER BY pinned DESC, " + timeColumn + " DESC, id DESC";
        query.last(order + " LIMIT " + (size + 1));
        List<Conversation> rows = conversationMapper.selectList(query);

        boolean hasMore = rows.size() > size;
        List<Conversation> page = hasMore ? rows.subList(0, size) : rows;
        String nextCursor = null;
        if (hasMore && !page.isEmpty()) {
            Conversation last = page.get(page.size() - 1);
            String key = cursorKey(sortKey, Boolean.TRUE.equals(last.getPinned()));
            if (byMessages) {
                nextCursor = CursorCodec.encodeMillis(
                        key, last.getMessageCount() == null ? 0L : last.getMessageCount(), last.getId());
            } else {
                LocalDateTime sortAt = byCreated
                        ? last.getCreatedAt()
                        : (last.getLastMessageAt() != null ? last.getLastMessageAt() : last.getCreatedAt());
                nextCursor = CursorCodec.encode(key, sortAt, last.getId());
            }
        }
        List<ConversationVO> items = page.stream().map(c -> toVo(c, false)).toList();
        return PageResponse.of(items, nextCursor);
    }

    public ConversationVO create(String userId, CreateConversationRequest request) {
        String title = normalizeCreateTitle(request.title());
        User user = userService.findById(userId);
        String mode = StringUtils.hasText(request.defaultMode())
                ? ProfilePolicy.requireMode(request.defaultMode())
                : (user != null ? user.getDefaultMode() : ProfilePolicy.MODE_AUTO);
        List<String> kbIds = normalizeKbIds(request.kbIds());

        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        Conversation conversation = new Conversation();
        conversation.setId(Ulid.generate());
        conversation.setUserId(userId);
        conversation.setTitle(title);
        conversation.setPinned(false);
        conversation.setArchived(0);
        conversation.setMessageCount(0);
        conversation.setLastKbIds(kbIds);
        conversation.setDefaultMode(ProfilePolicy.isValidMode(mode) ? mode : ProfilePolicy.MODE_AUTO);
        conversation.setWorkspaceNodeId(resolveWorkspaceFolder(userId, request.workspaceNodeId()));
        conversation.setVersion(0);
        conversation.setCreatedAt(now);
        conversation.setUpdatedAt(now);
        conversation.setDeleted(0);
        conversationMapper.insert(conversation);
        return toVo(conversation, true);
    }

    public ConversationVO get(String userId, String conversationId) {
        return toVo(requireOwned(userId, conversationId), true);
    }

    public ConversationVO update(String userId, String conversationId, UpdateConversationRequest request) {
        Conversation conversation = requireOwned(userId, conversationId);

        Conversation patch = new Conversation();
        patch.setId(conversation.getId());
        if (request.title() != null) {
            patch.setTitle(requireTitle(request.title()));
        }
        if (request.pinned() != null) {
            patch.setPinned(request.pinned());
        }
        if (request.tags() != null) {
            patch.setTags(String.join(",", normalizeTags(request.tags())));
        }
        if (request.archived() != null) {
            patch.setArchived(Boolean.TRUE.equals(request.archived()) ? 1 : 0);
        }
        // T-03：会话默认路由模式，非法值按 40000 返回，避免写入脏数据
        if (request.defaultMode() != null) {
            patch.setDefaultMode(ProfilePolicy.requireMode(request.defaultMode()));
        }
        // 默认模型：空串表示清空，非空必须存在且启用；清空需显式 update 才能写入 NULL
        boolean clearDefaultModel = false;
        if (request.defaultModelId() != null) {
            String modelId = request.defaultModelId().trim();
            if (modelId.isEmpty()) {
                clearDefaultModel = true;
            } else {
                modelConfigService.requireEnabled(modelId, userId);
                patch.setDefaultModelId(modelId);
            }
        }
        // 工作空间绑定：空串表示解绑，非空必须是当前用户的文件夹
        boolean clearWorkspace = false;
        if (request.workspaceNodeId() != null) {
            String folderId = request.workspaceNodeId().trim();
            if (folderId.isEmpty()) {
                clearWorkspace = true;
            } else {
                workspaceService.requireFolder(userId, folderId);
                patch.setWorkspaceNodeId(folderId);
            }
        }
        if (patch.getTitle() != null || patch.getPinned() != null
                || patch.getTags() != null || patch.getArchived() != null
                || patch.getDefaultMode() != null || patch.getDefaultModelId() != null
                || patch.getWorkspaceNodeId() != null) {
            patch.setUpdatedAt(LocalDateTime.now(ZoneOffset.UTC));
            conversationMapper.updateById(patch);
        }
        if (clearDefaultModel) {
            conversationMapper.update(null, Wrappers.<Conversation>lambdaUpdate()
                    .set(Conversation::getDefaultModelId, null)
                    .set(Conversation::getUpdatedAt, LocalDateTime.now(ZoneOffset.UTC))
                    .eq(Conversation::getId, conversation.getId())
                    .eq(Conversation::getUserId, userId));
        }
        if (clearWorkspace) {
            conversationMapper.update(null, Wrappers.<Conversation>lambdaUpdate()
                    .set(Conversation::getWorkspaceNodeId, null)
                    .set(Conversation::getUpdatedAt, LocalDateTime.now(ZoneOffset.UTC))
                    .eq(Conversation::getId, conversation.getId())
                    .eq(Conversation::getUserId, userId));
        }
        return toVo(requireOwned(userId, conversationId), true);
    }

    /**
     * 会话批量操作：archive / unarchive / delete / tag，返回实际影响条数。
     */
    @Transactional
    public int batch(String userId, BatchConversationRequest request) {
        String action = request.action() == null ? "" : request.action().trim().toLowerCase(java.util.Locale.ROOT);
        List<String> ids = normalizeBatchIds(request.ids());
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);

        switch (action) {
            case "archive", "unarchive" -> {
                int archived = "archive".equals(action) ? 1 : 0;
                return conversationMapper.update(null, Wrappers.<Conversation>lambdaUpdate()
                        .set(Conversation::getArchived, archived)
                        .set(Conversation::getUpdatedAt, now)
                        .eq(Conversation::getUserId, userId)
                        .in(Conversation::getId, ids));
            }
            case "tag" -> {
                return conversationMapper.update(null, Wrappers.<Conversation>lambdaUpdate()
                        .set(Conversation::getTags, String.join(",", normalizeTags(request.tags())))
                        .set(Conversation::getUpdatedAt, now)
                        .eq(Conversation::getUserId, userId)
                        .in(Conversation::getId, ids));
            }
            case "delete" -> {
                int count = conversationMapper.update(null, Wrappers.<Conversation>lambdaUpdate()
                        .set(Conversation::getDeleted, 1)
                        .set(Conversation::getDeletedAt, now)
                        .eq(Conversation::getUserId, userId)
                        .in(Conversation::getId, ids));
                messageMapper.update(null, Wrappers.<Message>lambdaUpdate()
                        .set(Message::getDeleted, 1)
                        .in(Message::getConversationId, ids));
                return count;
            }
            default -> throw new BusinessException(ErrorCode.BAD_REQUEST,
                    "不支持的批量动作：" + request.action() + "，可选 archive/unarchive/delete/tag");
        }
    }

    @Transactional
    public void delete(String userId, String conversationId) {
        Conversation conversation = requireOwned(userId, conversationId);
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);

        conversationMapper.update(null, Wrappers.<Conversation>lambdaUpdate()
                .set(Conversation::getDeleted, 1)
                .set(Conversation::getDeletedAt, now)
                .eq(Conversation::getId, conversation.getId())
                .eq(Conversation::getUserId, userId));

        messageMapper.update(null, Wrappers.<Message>lambdaUpdate()
                .set(Message::getDeleted, 1)
                .eq(Message::getConversationId, conversation.getId()));
    }

    /**
     * 校验归属，越权、不存在、已删除统一返回 20004。
     */
    public Conversation requireOwned(String userId, String conversationId) {
        if (!StringUtils.hasText(conversationId)) {
            throw new BusinessException(ErrorCode.CONVERSATION_NOT_FOUND);
        }
        Conversation conversation = conversationMapper.selectOne(Wrappers.<Conversation>lambdaQuery()
                .eq(Conversation::getId, conversationId)
                .eq(Conversation::getUserId, userId));
        if (conversation == null) {
            throw new BusinessException(ErrorCode.CONVERSATION_NOT_FOUND);
        }
        return conversation;
    }

    public ConversationVO toVo(Conversation conversation, boolean withSummary) {
        List<String> kbIds = conversation.getLastKbIds() == null ? List.of() : conversation.getLastKbIds();
        return new ConversationVO(
                conversation.getId(),
                conversation.getTitle(),
                Boolean.TRUE.equals(conversation.getPinned()),
                parseTags(conversation.getTags()),
                conversation.getArchived() != null && conversation.getArchived() == 1,
                conversation.getMessageCount() == null ? 0 : conversation.getMessageCount(),
                toEpochMillis(conversation.getLastMessageAt()),
                conversation.getDefaultMode(),
                conversation.getDefaultModelId(),
                conversation.getWorkspaceNodeId(),
                // 列表页只需要绑定标识，详情页才解析目录路径，避免每行一次查询
                withSummary ? workspacePath(conversation.getUserId(), conversation.getWorkspaceNodeId()) : null,
                kbIds,
                withSummary ? conversation.getSummary() : null,
                toEpochMillis(conversation.getCreatedAt()),
                toEpochMillis(conversation.getUpdatedAt()));
    }

    /** 校验并返回可绑定的工作空间目录标识 */
    private String resolveWorkspaceFolder(String userId, String rawFolderId) {
        if (!StringUtils.hasText(rawFolderId)) {
            return null;
        }
        WorkspaceNode folder = workspaceService.requireFolder(userId, rawFolderId.trim());
        return folder.getId();
    }

    private String workspacePath(String userId, String nodeId) {
        if (!StringUtils.hasText(nodeId)) {
            return null;
        }
        try {
            return workspaceService.requireNode(userId, nodeId).getPath();
        } catch (BusinessException ex) {
            return null;
        }
    }

    private String normalizeCreateTitle(String raw) {
        if (raw == null) {
            return DEFAULT_TITLE;
        }
        String title = raw.trim();
        if (title.isEmpty()) {
            return DEFAULT_TITLE;
        }
        if (title.length() > TITLE_MAX) {
            throw new BusinessException(ErrorCode.TEXT_INVALID, "标题不能超过 200 个字符");
        }
        return title;
    }

    /** PATCH 允许清空标题？契约明确返回 20005，因此空字符串视为非法。 */
    private String requireTitle(String raw) {
        String title = raw.trim();
        if (title.isEmpty() || title.length() > TITLE_MAX) {
            throw new BusinessException(ErrorCode.TEXT_INVALID, "标题需为 1-200 个字符");
        }
        return title;
    }

    private List<String> normalizeKbIds(List<String> kbIds) {
        List<String> raw = kbIds == null ? List.of() : kbIds;
        List<String> ids = raw.stream()
                .map(id -> id == null ? "" : id.trim())
                .filter(StringUtils::hasText)
                .distinct()
                .toList();
        if (ids.size() > 3) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "知识库最多选择 3 个");
        }
        return ids;
    }

    /** 标签归一化：去空白、去重，最多 5 个，单个不超过 12 个字符。 */
    private List<String> normalizeTags(List<String> tags) {
        List<String> raw = tags == null ? List.of() : tags;
        List<String> normalized = raw.stream()
                .map(tag -> tag == null ? "" : tag.trim())
                .filter(StringUtils::hasText)
                .distinct()
                .toList();
        if (normalized.size() > 5) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "标签最多 5 个");
        }
        for (String tag : normalized) {
            if (tag.length() > 12) {
                throw new BusinessException(ErrorCode.BAD_REQUEST, "单个标签不能超过 12 个字符");
            }
        }
        return normalized;
    }

    private List<String> parseTags(String raw) {
        if (!StringUtils.hasText(raw)) {
            return List.of();
        }
        return java.util.Arrays.stream(raw.split(","))
                .map(String::trim)
                .filter(tag -> !tag.isEmpty())
                .toList();
    }

    /** 批量入参归一化：去空白、去重，单次最多 50 个。 */
    private List<String> normalizeBatchIds(List<String> ids) {
        List<String> raw = ids == null ? List.of() : ids;
        List<String> targets = raw.stream()
                .map(id -> id == null ? "" : id.trim())
                .filter(StringUtils::hasText)
                .distinct()
                .toList();
        if (targets.isEmpty()) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "会话 ID 不能为空");
        }
        if (targets.size() > 50) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "单次最多处理 50 个会话");
        }
        return targets;
    }

    private int normalizeLimit(int limit) {
        if (limit < 1 || limit > PAGE_MAX) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "limit 需在 1-50 之间");
        }
        return limit;
    }

    /** 转义 LIKE 通配符，避免用户输入 {@code %} 导致全表扫描。 */
    private String escapeLike(String value) {
        return value.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
    }

    /** 游标键前缀绑定排序维度与置顶标记，保证跨排序、跨置顶边界翻页时键集条件正确。 */
    private String cursorKey(String sortKey, boolean pinned) {
        return cursorPrefix(sortKey) + (pinned ? "1" : "0");
    }

    private String cursorPrefix(String sortKey) {
        return switch (sortKey) {
            case SORT_CREATED -> "cre";
            case SORT_MESSAGES -> "msg";
            default -> "rec";
        };
    }

    private String normalizeSort(String sort) {
        if (!StringUtils.hasText(sort)) {
            return SORT_RECENT;
        }
        String value = sort.trim().toLowerCase(java.util.Locale.ROOT);
        if (!SORT_RECENT.equals(value) && !SORT_CREATED.equals(value) && !SORT_MESSAGES.equals(value)) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "sort 仅支持 recent、created、messages");
        }
        return value;
    }

    private Long toEpochMillis(LocalDateTime value) {
        return value == null ? null : value.toInstant(ZoneOffset.UTC).toEpochMilli();
    }
}
