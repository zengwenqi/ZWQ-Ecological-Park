package com.agenthub.memory.service;

import com.agenthub.common.api.PageResult;
import com.agenthub.common.error.BusinessException;
import com.agenthub.common.error.ErrorCode;
import com.agenthub.common.util.Ulid;
import com.agenthub.config.AppProperties;
import com.agenthub.conversation.entity.Message;
import com.agenthub.conversation.mapper.MessageMapper;
import com.agenthub.memory.agent.HttpMemoryAgentClient;
import com.agenthub.memory.entity.MemoryItem;
import com.agenthub.memory.mapper.MemoryItemMapper;
import com.agenthub.memory.vo.MemoryClearVO;
import com.agenthub.memory.vo.MemoryExportVO;
import com.agenthub.memory.vo.MemorySettingsVO;
import com.agenthub.memory.vo.MemoryVO;
import com.agenthub.user.entity.User;
import com.agenthub.user.mapper.UserMapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 长期记忆管理，接口见 05 §12.5 M-01~M-06。
 *
 * <p>开关关闭时管理接口统一返回 50004，仅开关读写本身可用，避免用户无法重新开启。
 * 记忆抽取由对话链路在开关开启时调用 {@link #capture}，未接入智能面时走本地规则。</p>
 */
@Service
public class MemoryService {

    private static final Logger log = LoggerFactory.getLogger(MemoryService.class);

    /** 单用户记忆条数上限，契约错误码 50005 */
    public static final int MAX_ITEMS = 200;
    private static final int PAGE_SIZE_MAX = 100;
    /** 单轮注入上限与单条长度上限，契约 §11.9 */
    private static final int INJECT_LIMIT = 5;
    private static final int INJECT_VALUE_MAX = 120;
    /** 参与打分的候选池，避免一次读取全部记忆 */
    private static final int INJECT_POOL = 50;
    /** 智能面抽取触发间隔，契约 04 §8.3 为每 6 轮一次 */
    private static final int EXTRACT_ROUND_INTERVAL = 6;
    /** 单次抽取携带的最近消息数，6 轮用户 + 6 轮助手 */
    private static final int EXTRACT_WINDOW = 12;
    /** 契约 04 §8.3 的入库置信度下限 */
    private static final double EXTRACT_MIN_CONFIDENCE = 0.60D;

    private final MemoryItemMapper memoryItemMapper;
    private final UserMapper userMapper;
    private final MessageMapper messageMapper;
    private final HttpMemoryAgentClient memoryAgentClient;
    private final AppProperties properties;

    public MemoryService(MemoryItemMapper memoryItemMapper,
                         UserMapper userMapper,
                         MessageMapper messageMapper,
                         HttpMemoryAgentClient memoryAgentClient,
                         AppProperties properties) {
        this.memoryItemMapper = memoryItemMapper;
        this.userMapper = userMapper;
        this.messageMapper = messageMapper;
        this.memoryAgentClient = memoryAgentClient;
        this.properties = properties;
    }

    public PageResult<MemoryVO> list(String userId, String type, String status, String keyword,
                                     String sort, int page, int size) {
        requireEnabled(userId);
        int currentPage = Math.max(1, page);
        int pageSize = Math.min(Math.max(1, size), PAGE_SIZE_MAX);
        String statusFilter = StringUtils.hasText(status) ? status : MemoryItem.STATUS_ACTIVE;
        String keywordFilter = StringUtils.hasText(keyword) ? keyword.trim() : null;

        var query = Wrappers.<MemoryItem>lambdaQuery()
                .eq(MemoryItem::getUserId, userId)
                .eq(MemoryItem::getStatus, statusFilter)
                .eq(StringUtils.hasText(type), MemoryItem::getType, type)
                .and(keywordFilter != null, wrapper -> wrapper
                        .like(MemoryItem::getValue, keywordFilter)
                        .or()
                        .like(MemoryItem::getMemKey, keywordFilter));
        long total = memoryItemMapper.selectCount(query);
        String sortKey = sort == null ? "" : sort;
        if ("lastHit".equals(sortKey)) {
            query.orderByDesc(MemoryItem::getLastHitAt);
        } else if ("confidence".equals(sortKey)) {
            query.orderByDesc(MemoryItem::getConfidence);
        }
        List<MemoryItem> rows = memoryItemMapper.selectList(query
                // 次排序按新增时间，避免命中注入刷新 updated_at 后把旧记忆排到最前
                .orderByDesc(MemoryItem::getCreatedAt)
                .last("LIMIT " + pageSize + " OFFSET " + (long) (currentPage - 1) * pageSize));
        return new PageResult<>(rows.stream().map(this::toVo).toList(), total, currentPage, pageSize);
    }

    /**
     * 删除单条记忆。Mock 关闭且 {@code agenthub.agent.memory.manage-enabled=true} 时
     * 先校验归属，再调用 Python I-10 物理删除，成功后 Java 不再写库；
     * 其余情况仍按本地软删除处理。
     */
    public void delete(String userId, String memoryId) {
        requireEnabled(userId);
        MemoryItem item = memoryItemMapper.selectById(memoryId);
        if (item == null || !userId.equals(item.getUserId())
                || MemoryItem.STATUS_DELETED.equals(item.getStatus())) {
            throw new BusinessException(ErrorCode.MEMORY_NOT_FOUND);
        }
        if (remoteManageEnabled()) {
            HttpMemoryAgentClient.ManageResult result = memoryAgentClient.deleteItem(userId, memoryId);
            if (result.success()) {
                log.info("记忆删除 userId={} memoryId={} remote=true", userId, memoryId);
                return;
            }
            if (HttpMemoryAgentClient.NOT_FOUND_ERROR_CODE.equals(result.errorCode())) {
                throw new BusinessException(ErrorCode.MEMORY_NOT_FOUND);
            }
            throw new BusinessException(ErrorCode.MEMORY_WRITE_FAILED, "记忆删除失败，请稍后重试");
        }
        MemoryItem patch = new MemoryItem();
        patch.setId(memoryId);
        patch.setStatus(MemoryItem.STATUS_DELETED);
        patch.setUpdatedAt(LocalDateTime.now(ZoneOffset.UTC));
        memoryItemMapper.updateById(patch);
        log.info("记忆删除 userId={} memoryId={}", userId, memoryId);
    }

    /**
     * 清空记忆。远端管理开启时由 Python I-11 物理删除并返回删除条数；
     * 否则置为 deleted 并统计受影响条数。
     */
    public MemoryClearVO clear(String userId) {
        requireEnabled(userId);
        if (remoteManageEnabled()) {
            HttpMemoryAgentClient.ManageResult result = memoryAgentClient.clearItems(userId);
            if (result.success()) {
                log.info("记忆清空 userId={} count={} remote=true", userId, result.deleted());
                return new MemoryClearVO(result.deleted());
            }
            throw new BusinessException(ErrorCode.MEMORY_WRITE_FAILED, "记忆清空失败，请稍后重试");
        }
        long count = memoryItemMapper.selectCount(Wrappers.<MemoryItem>lambdaQuery()
                .eq(MemoryItem::getUserId, userId)
                .ne(MemoryItem::getStatus, MemoryItem.STATUS_DELETED));
        if (count > 0) {
            memoryItemMapper.update(null, Wrappers.<MemoryItem>lambdaUpdate()
                    .set(MemoryItem::getStatus, MemoryItem.STATUS_DELETED)
                    .set(MemoryItem::getUpdatedAt, LocalDateTime.now(ZoneOffset.UTC))
                    .eq(MemoryItem::getUserId, userId)
                    .ne(MemoryItem::getStatus, MemoryItem.STATUS_DELETED));
        }
        log.info("记忆清空 userId={} count={}", userId, count);
        return new MemoryClearVO(count);
    }

    public MemorySettingsVO settings(String userId) {
        User user = requireUser(userId);
        List<Map<String, Object>> grouped = memoryItemMapper.selectMaps(Wrappers.<MemoryItem>query()
                .select("type", "status", "COUNT(*) AS cnt")
                .eq("user_id", userId)
                .ne("status", MemoryItem.STATUS_DELETED)
                .groupBy("type", "status"));
        long itemCount = 0;
        long activeCount = 0;
        long archivedCount = 0;
        Map<String, Long> typeCounts = new LinkedHashMap<>();
        typeCounts.put("preference", 0L);
        typeCounts.put("fact", 0L);
        typeCounts.put("constraint", 0L);
        for (Map<String, Object> row : grouped) {
            String type = String.valueOf(row.get("type"));
            String status = String.valueOf(row.get("status"));
            long count = ((Number) row.get("cnt")).longValue();
            itemCount += count;
            if (MemoryItem.STATUS_ACTIVE.equals(status)) {
                activeCount += count;
                typeCounts.merge(type, count, Long::sum);
            } else if (MemoryItem.STATUS_ARCHIVED.equals(status)) {
                archivedCount += count;
            }
        }
        List<MemoryItem> latest = memoryItemMapper.selectList(Wrappers.<MemoryItem>lambdaQuery()
                .select(MemoryItem::getCreatedAt)
                .eq(MemoryItem::getUserId, userId)
                .ne(MemoryItem::getStatus, MemoryItem.STATUS_DELETED)
                .orderByDesc(MemoryItem::getCreatedAt)
                .last("LIMIT 1"));
        Long lastExtractedAt = latest.isEmpty() ? null : toMillis(latest.get(0).getCreatedAt());
        List<MemoryItem> lastUsed = memoryItemMapper.selectList(Wrappers.<MemoryItem>lambdaQuery()
                .select(MemoryItem::getLastHitAt)
                .eq(MemoryItem::getUserId, userId)
                .ne(MemoryItem::getStatus, MemoryItem.STATUS_DELETED)
                .isNotNull(MemoryItem::getLastHitAt)
                .orderByDesc(MemoryItem::getLastHitAt)
                .last("LIMIT 1"));
        Long lastUsedAt = lastUsed.isEmpty() ? null : toMillis(lastUsed.get(0).getLastHitAt());
        return new MemorySettingsVO(Boolean.TRUE.equals(user.getMemoryEnabled()), itemCount,
                activeCount, archivedCount, typeCounts, lastExtractedAt, lastUsedAt);
    }

    public MemorySettingsVO updateSettings(String userId, boolean enabled) {
        User user = requireUser(userId);
        User patch = new User();
        patch.setId(userId);
        patch.setMemoryEnabled(enabled);
        patch.setUpdatedAt(LocalDateTime.now(ZoneOffset.UTC));
        userMapper.updateById(patch);
        return settings(userId);
    }

    public MemoryExportVO export(String userId) {
        requireEnabled(userId);
        List<MemoryItem> rows = memoryItemMapper.selectList(Wrappers.<MemoryItem>lambdaQuery()
                .eq(MemoryItem::getUserId, userId)
                .ne(MemoryItem::getStatus, MemoryItem.STATUS_DELETED)
                .orderByDesc(MemoryItem::getCreatedAt));
        return new MemoryExportVO(System.currentTimeMillis(), userId, rows.stream().map(this::toVo).toList());
    }

    /**
     * 对话链路调用：开关开启时抽取长期记忆，失败只记录日志，不影响生成。
     *
     * <p>Mock 关闭且 {@code agenthub.agent.memory.extract-enabled=true} 时，每 6 轮把最近消息
     * 交给 Python I-09，由 Python 完成抽取、去重与落库；其余情况或智能面失败时回退本地规则。</p>
     */
    public void capture(String userId, String conversationId, String messageId, String content) {
        User user = userMapper.selectById(userId);
        if (user == null || !Boolean.TRUE.equals(user.getMemoryEnabled())) {
            return;
        }
        try {
            if (remoteExtractionEnabled() && isExtractRound(conversationId)) {
                HttpMemoryAgentClient.ExtractResult result = memoryAgentClient.extract(
                        userId, conversationId, recentMessageIds(conversationId), EXTRACT_MIN_CONFIDENCE);
                if (result.success()) {
                    return;
                }
                log.warn("智能面记忆抽取不可用，回退本地规则 userId={} errorCode={}",
                        userId, result.errorCode());
            }
            captureLocally(userId, conversationId, messageId, content);
        } catch (RuntimeException ex) {
            log.warn("记忆抽取失败 userId={}，本轮跳过", userId, ex);
        }
    }

    /**
     * 本地规则抽取：Python 未启用或抽取失败时的兜底，逐条去重后落库。
     */
    private void captureLocally(String userId, String conversationId, String messageId, String content) {
        List<MemoryExtractor.Extracted> candidates = MemoryExtractor.extract(content);
        if (candidates.isEmpty()) {
            return;
        }
        long existing = memoryItemMapper.selectCount(Wrappers.<MemoryItem>lambdaQuery()
                .eq(MemoryItem::getUserId, userId)
                .ne(MemoryItem::getStatus, MemoryItem.STATUS_DELETED));
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        for (MemoryExtractor.Extracted candidate : candidates) {
            long duplicate = memoryItemMapper.selectCount(Wrappers.<MemoryItem>lambdaQuery()
                    .eq(MemoryItem::getUserId, userId)
                    .eq(MemoryItem::getMemKey, candidate.key())
                    .eq(MemoryItem::getValue, candidate.value())
                    .ne(MemoryItem::getStatus, MemoryItem.STATUS_DELETED));
            if (duplicate > 0) {
                continue;
            }
            BigDecimal confidence = BigDecimal.valueOf(candidate.confidence())
                    .setScale(3, RoundingMode.HALF_UP);
            // 具体键（如「回答风格」「所在城市」）同键不同值视为更新，避免重复堆积
            if (isSpecificKey(candidate.key())) {
                List<MemoryItem> sameKey = memoryItemMapper.selectList(Wrappers.<MemoryItem>lambdaQuery()
                        .eq(MemoryItem::getUserId, userId)
                        .eq(MemoryItem::getMemKey, candidate.key())
                        .eq(MemoryItem::getStatus, MemoryItem.STATUS_ACTIVE)
                        .orderByDesc(MemoryItem::getUpdatedAt)
                        .last("LIMIT 1"));
                if (!sameKey.isEmpty()) {
                    memoryItemMapper.update(null, Wrappers.<MemoryItem>lambdaUpdate()
                            .set(MemoryItem::getValue, candidate.value())
                            .set(MemoryItem::getConfidence, confidence)
                            .set(MemoryItem::getSourceConversationId, conversationId)
                            .set(MemoryItem::getSourceMessageId, messageId)
                            .set(MemoryItem::getUpdatedAt, now)
                            .eq(MemoryItem::getId, sameKey.get(0).getId()));
                    continue;
                }
            }
            if (existing >= MAX_ITEMS) {
                log.warn("记忆条数已达上限 userId={} limit={}", userId, MAX_ITEMS);
                break;
            }
            MemoryItem item = new MemoryItem();
            item.setId(Ulid.generate());
            item.setUserId(userId);
            item.setType(candidate.type());
            item.setMemKey(candidate.key());
            item.setValue(candidate.value());
            item.setConfidence(confidence);
            item.setSourceConversationId(conversationId);
            item.setSourceMessageId(messageId);
            item.setStatus(MemoryItem.STATUS_ACTIVE);
            item.setCreatedAt(now);
            item.setUpdatedAt(now);
            memoryItemMapper.insert(item);
            existing++;
        }
    }

    /** 泛化键可能承载多条不同内容，不做同键覆盖，避免姓名被城市等覆盖 */
    private static boolean isSpecificKey(String key) {
        return !("个人信息".equals(key) || "个人偏好".equals(key) || "交流约束".equals(key));
    }

    /**
     * 契约 04 §8.3：每 6 轮触发一次，按会话内用户消息数取模判断。
     */
    private boolean isExtractRound(String conversationId) {
        Long rounds = messageMapper.selectCount(Wrappers.<Message>lambdaQuery()
                .eq(Message::getConversationId, conversationId)
                .eq(Message::getRole, Message.ROLE_USER));
        return rounds != null && rounds > 0 && rounds % EXTRACT_ROUND_INTERVAL == 0;
    }

    /**
     * 取最近 12 条已落定消息（跳过本轮待生成的助手占位），按时间升序返回。
     */
    private List<String> recentMessageIds(String conversationId) {
        List<Message> rows = messageMapper.selectList(Wrappers.<Message>lambdaQuery()
                .select(Message::getId)
                .eq(Message::getConversationId, conversationId)
                .ne(Message::getStatus, Message.STATUS_PENDING)
                .orderByDesc(Message::getCreatedAt)
                .orderByDesc(Message::getId)
                .last("LIMIT " + EXTRACT_WINDOW));
        List<String> ids = new ArrayList<>(rows.size());
        for (int i = rows.size() - 1; i >= 0; i--) {
            String id = rows.get(i).getId();
            if (StringUtils.hasText(id)) {
                ids.add(id);
            }
        }
        return ids;
    }

    private boolean remoteExtractionEnabled() {
        AppProperties.Agent agent = properties == null ? null : properties.agent();
        AppProperties.Agent.Memory memory = agent == null ? null : agent.memory();
        return memoryAgentClient != null && memory != null
                && !agent.mockEnabled() && memory.extractEnabled();
    }

    /**
     * I-10/I-11 生效条件与抽取一致：非 Mock 且 {@code manage-enabled=true}。
     */
    private boolean remoteManageEnabled() {
        AppProperties.Agent agent = properties == null ? null : properties.agent();
        AppProperties.Agent.Memory memory = agent == null ? null : agent.memory();
        return memoryAgentClient != null && memory != null
                && !agent.mockEnabled() && memory.manageEnabled();
    }

    /**
     * 对话链路调用：开关开启时挑选与提问相关的记忆用于注入，契约见 05 §11.9。
     *
     * <p>未接入智能面时用本地字符二元组重合度打分；记忆总量很少时兜底注入少量，
     * 避免新用户始终看不到「已记忆」提示。单条 value 截断到 120 字符，最多 5 条。</p>
     */
    public List<MemoryVO> searchForInjection(String userId, String content, int limit) {
        User user = userMapper.selectById(userId);
        if (user == null || !Boolean.TRUE.equals(user.getMemoryEnabled())) {
            return List.of();
        }
        try {
            List<MemoryItem> pool = memoryItemMapper.selectList(Wrappers.<MemoryItem>lambdaQuery()
                    .eq(MemoryItem::getUserId, userId)
                    .eq(MemoryItem::getStatus, MemoryItem.STATUS_ACTIVE)
                    .orderByDesc(MemoryItem::getUpdatedAt)
                    .last("LIMIT " + INJECT_POOL));
            if (pool.isEmpty()) {
                return List.of();
            }
            Set<String> probe = bigrams(content);
            List<Scored> scored = new ArrayList<>(pool.size());
            for (MemoryItem item : pool) {
                String text = (item.getMemKey() == null ? "" : item.getMemKey())
                        + (item.getValue() == null ? "" : item.getValue());
                scored.add(new Scored(item, overlap(probe, bigrams(text))));
            }
            scored.sort(Comparator.comparingInt(Scored::score).reversed());

            int take = Math.min(Math.max(1, limit), INJECT_LIMIT);
            boolean anyHit = scored.get(0).score() > 0;
            if (!anyHit && pool.size() > 3) {
                return List.of();
            }
            List<MemoryItem> selected = scored.stream()
                    .filter(item -> !anyHit || item.score() > 0)
                    .limit(anyHit ? take : Math.min(take, 3))
                    .map(Scored::item)
                    .toList();
            LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
            memoryItemMapper.update(null, Wrappers.<MemoryItem>lambdaUpdate()
                    .set(MemoryItem::getLastHitAt, now)
                    .in(MemoryItem::getId, selected.stream().map(MemoryItem::getId).toList()));
            return selected.stream().map(this::toInjectionVo).toList();
        } catch (RuntimeException ex) {
            log.warn("记忆检索失败 userId={}，本轮跳过注入", userId, ex);
            return List.of();
        }
    }

    private MemoryVO toInjectionVo(MemoryItem item) {
        MemoryVO vo = toVo(item);
        String value = vo.value() == null ? "" : vo.value();
        String trimmed = value.length() > INJECT_VALUE_MAX ? value.substring(0, INJECT_VALUE_MAX) : value;
        return new MemoryVO(vo.id(), vo.type(), vo.key(), trimmed, vo.confidence(), vo.status(),
                vo.lastHitAt(), vo.createdAt(), vo.updatedAt());
    }

    private static Set<String> bigrams(String text) {
        if (text == null || text.isBlank()) {
            return Set.of();
        }
        String normalized = text.toLowerCase(Locale.ROOT).replaceAll("[\\s\\p{Punct}]+", "");
        if (normalized.length() < 2) {
            return normalized.isEmpty() ? Set.of() : Set.of(normalized);
        }
        int limit = Math.min(normalized.length(), 400);
        Set<String> grams = new HashSet<>();
        for (int i = 0; i + 1 < limit; i++) {
            grams.add(normalized.substring(i, i + 2));
        }
        return grams;
    }

    private static int overlap(Set<String> left, Set<String> right) {
        if (left.isEmpty() || right.isEmpty()) {
            return 0;
        }
        int hits = 0;
        for (String gram : left) {
            if (right.contains(gram)) {
                hits++;
            }
        }
        return hits;
    }

    private MemoryVO toVo(MemoryItem item) {
        double confidence = item.getConfidence() == null ? 0D : item.getConfidence().doubleValue();
        return new MemoryVO(item.getId(), item.getType(), item.getMemKey(), item.getValue(),
                confidence, item.getStatus(), toMillis(item.getLastHitAt()),
                toMillis(item.getCreatedAt()), toMillis(item.getUpdatedAt()));
    }

    private User requireUser(String userId) {
        User user = userMapper.selectById(userId);
        if (user == null) {
            throw new BusinessException(ErrorCode.UNAUTHORIZED);
        }
        return user;
    }

    private void requireEnabled(String userId) {
        User user = requireUser(userId);
        if (!Boolean.TRUE.equals(user.getMemoryEnabled())) {
            throw new BusinessException(ErrorCode.MEMORY_DISABLED, "长期记忆未开启，请先在设置中开启");
        }
    }

    private static Long toMillis(LocalDateTime time) {
        return time == null ? null : time.toInstant(ZoneOffset.UTC).toEpochMilli();
    }

    private record Scored(MemoryItem item, int score) {
    }
}
