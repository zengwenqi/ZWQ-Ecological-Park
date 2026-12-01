package com.agenthub.conversation.service;

import com.agenthub.common.error.BusinessException;
import com.agenthub.common.error.ErrorCode;
import com.agenthub.common.util.Ulid;
import com.agenthub.conversation.dto.CreateConversationShareRequest;
import com.agenthub.conversation.entity.Conversation;
import com.agenthub.conversation.entity.ConversationShare;
import com.agenthub.conversation.entity.ConversationShareView;
import com.agenthub.conversation.mapper.ConversationShareMapper;
import com.agenthub.conversation.mapper.ConversationShareViewMapper;
import com.agenthub.conversation.mapper.ShareViewRows;
import com.agenthub.conversation.vo.ConversationShareVO;
import com.agenthub.conversation.vo.MessageVO;
import com.agenthub.conversation.vo.ShareSourceTrendVO;
import com.agenthub.conversation.vo.ShareStatsVO;
import com.agenthub.conversation.vo.ShareViewItemVO;
import com.agenthub.conversation.vo.ShareViewPageVO;
import com.agenthub.conversation.vo.SharedConversationVO;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 会话公开分享，契约见 05 §12.23、§12.24。
 *
 * <p>分享链接为匿名只读：只返回标题、消息正文与引用，不含用户 ID 与内部版本。
 * 撤销与过期统一按 {@code SHARE_NOT_FOUND} 处理，避免探测令牌是否存在。</p>
 */
@Service
public class ConversationShareService {

    private static final Logger log = LoggerFactory.getLogger(ConversationShareService.class);

    private static final int MAX_ACTIVE_PER_CONVERSATION = 10;
    private static final int MAX_EXPIRES_DAYS = 365;
    private static final int MAX_STATS_DAYS = 30;
    private static final int MAX_SOURCES = 5;
    private static final int MAX_VIEW_PAGE = 50;
    private static final int MAX_TREND_SOURCES = 10;
    private static final int SOURCE_MAX = 200;
    private static final int TITLE_MAX = 200;
    private static final String URL_PREFIX = "/shared/";
    private static final String DIRECT_SOURCE = "直接访问";

    private final ConversationShareMapper shareMapper;
    private final ConversationShareViewMapper viewMapper;
    private final ConversationService conversationService;
    private final MessageService messageService;

    public ConversationShareService(ConversationShareMapper shareMapper,
                                    ConversationShareViewMapper viewMapper,
                                    ConversationService conversationService,
                                    MessageService messageService) {
        this.shareMapper = shareMapper;
        this.viewMapper = viewMapper;
        this.conversationService = conversationService;
        this.messageService = messageService;
    }

    /** 列出会话的全部分享记录（含已撤销与已过期），按创建时间倒序。 */
    public List<ConversationShareVO> list(String userId, String conversationId) {
        conversationService.requireOwned(userId, conversationId);
        return shareMapper.selectList(Wrappers.<ConversationShare>lambdaQuery()
                        .eq(ConversationShare::getConversationId, conversationId)
                        .eq(ConversationShare::getOwnerId, userId)
                        .orderByDesc(ConversationShare::getCreatedAt)
                        .orderByDesc(ConversationShare::getId))
                .stream()
                .map(this::toVo)
                .toList();
    }

    @Transactional
    public ConversationShareVO create(String userId, String conversationId, CreateConversationShareRequest request) {
        Conversation conversation = conversationService.requireOwned(userId, conversationId);
        long active = shareMapper.selectCount(Wrappers.<ConversationShare>lambdaQuery()
                .eq(ConversationShare::getConversationId, conversationId)
                .eq(ConversationShare::getOwnerId, userId)
                .eq(ConversationShare::getRevoked, 0));
        if (active >= MAX_ACTIVE_PER_CONVERSATION) {
            throw new BusinessException(ErrorCode.SHARE_LIMIT);
        }

        Integer days = request == null ? null : request.expiresInDays();
        if (days != null && (days < 0 || days > MAX_EXPIRES_DAYS)) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "有效期需在 0-365 天之间");
        }
        String title = request == null ? null : request.title();
        if (StringUtils.hasText(title) && title.trim().length() > TITLE_MAX) {
            throw new BusinessException(ErrorCode.TEXT_INVALID, "分享标题不能超过 200 个字符");
        }

        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        ConversationShare share = new ConversationShare();
        share.setId(Ulid.generate());
        share.setConversationId(conversationId);
        share.setOwnerId(userId);
        share.setToken(Ulid.generate().toLowerCase(java.util.Locale.ROOT));
        share.setTitle(StringUtils.hasText(title) ? title.trim() : conversation.getTitle());
        share.setExpiresAt(days == null || days <= 0 ? null : now.plusDays(days));
        share.setRevoked(0);
        share.setViewCount(0);
        share.setCreatedAt(now);
        shareMapper.insert(share);
        return toVo(share);
    }

    /** 撤销分享，重复撤销幂等返回当前状态。 */
    public ConversationShareVO revoke(String userId, String shareId) {
        ConversationShare share = shareMapper.selectOne(Wrappers.<ConversationShare>lambdaQuery()
                .eq(ConversationShare::getId, shareId)
                .eq(ConversationShare::getOwnerId, userId));
        if (share == null) {
            throw new BusinessException(ErrorCode.SHARE_NOT_FOUND);
        }
        if (!Integer.valueOf(1).equals(share.getRevoked())) {
            shareMapper.update(null, Wrappers.<ConversationShare>lambdaUpdate()
                    .set(ConversationShare::getRevoked, 1)
                    .eq(ConversationShare::getId, share.getId()));
            share.setRevoked(1);
        }
        return toVo(share);
    }

    /**
     * 匿名访问：校验令牌有效性后累加访问次数并返回只读内容。
     */
    public SharedConversationVO view(String token) {
        return view(token, null, null, null);
    }

    /**
     * 匿名访问并记录访问明细，供分享统计使用；明细写入失败不影响正文返回。
     */
    @Transactional
    public SharedConversationVO view(String token, String ip, String userAgent, String referer) {
        ConversationShare share = requireActive(token);
        shareMapper.update(null, Wrappers.<ConversationShare>lambdaUpdate()
                .setSql("view_count = view_count + 1")
                .eq(ConversationShare::getId, share.getId()));
        recordVisit(share, ip, userAgent, referer);
        List<MessageVO> messages;
        try {
            messages = messageService.exportAll(share.getOwnerId(), share.getConversationId());
        } catch (BusinessException ex) {
            throw new BusinessException(ErrorCode.SHARE_NOT_FOUND);
        }
        List<SharedConversationVO.SharedMessageVO> items = messages.stream()
                .map(message -> new SharedConversationVO.SharedMessageVO(
                        message.id(),
                        message.role(),
                        message.content(),
                        message.createdAt(),
                        message.citations()))
                .toList();
        ConversationShareVO vo = toVo(share);
        return new SharedConversationVO(
                vo.title(),
                share.getConversationId(),
                vo.createdAt(),
                items.size(),
                (share.getViewCount() == null ? 0 : share.getViewCount()) + 1,
                items);
    }

    /**
     * 分享访问统计：总量、独立访客、今日访问、最近 N 天趋势（N 限制 1-30）与 Top 5 来源。
     */
    public ShareStatsVO stats(String userId, String conversationId, String shareId, int days) {
        requireShare(userId, conversationId, shareId);

        int window = Math.min(Math.max(1, days), MAX_STATS_DAYS);
        LocalDate today = LocalDate.now(ZoneOffset.UTC);
        LocalDateTime since = today.minusDays(window - 1L).atStartOfDay();
        Map<String, ShareViewRows.Daily> rows = viewMapper.daily(shareId, since).stream()
                .collect(Collectors.toMap(ShareViewRows.Daily::getDay, Function.identity(), (a, b) -> b));

        List<ShareStatsVO.DailyStat> series = new ArrayList<>(window);
        long todayViews = 0;
        for (int i = window - 1; i >= 0; i--) {
            LocalDate day = today.minusDays(i);
            String key = day.toString();
            ShareViewRows.Daily row = rows.get(key);
            long views = row == null || row.getViews() == null ? 0 : row.getViews();
            long visitors = row == null || row.getVisitors() == null ? 0 : row.getVisitors();
            series.add(new ShareStatsVO.DailyStat(key, views, visitors));
            if (i == 0) {
                todayViews = views;
            }
        }

        long total = viewMapper.selectCount(Wrappers.<ConversationShareView>lambdaQuery()
                .eq(ConversationShareView::getShareId, shareId));
        ConversationShareView last = viewMapper.selectOne(Wrappers.<ConversationShareView>lambdaQuery()
                .eq(ConversationShareView::getShareId, shareId)
                .orderByDesc(ConversationShareView::getViewedAt)
                .last("LIMIT 1"));
        return new ShareStatsVO(
                shareId,
                total,
                viewMapper.distinctVisitors(shareId),
                todayViews,
                last == null ? null : toEpochMillis(last.getViewedAt()),
                series,
                topSources(shareId));
    }

    /**
     * 分享访问明细分页，按访问时间倒序；页码从 1 开始，每页最多 50 条。
     * {@code source} 可选，按来源域名过滤，「直接访问」匹配空 Referer。
     */
    public ShareViewPageVO views(String userId, String conversationId, String shareId,
                                 int page, int size, String source) {
        requireShare(userId, conversationId, shareId);
        int current = Math.max(1, page);
        int pageSize = Math.min(Math.max(1, size), MAX_VIEW_PAGE);
        String domain = normalizeSource(source);
        long total = viewMapper.selectCount(viewQuery(shareId, domain));
        long offset = (long) (current - 1) * pageSize;
        List<ShareViewItemVO> items = viewMapper.selectList(viewQuery(shareId, domain)
                        .orderByDesc(ConversationShareView::getViewedAt)
                        .orderByDesc(ConversationShareView::getId)
                        .last("LIMIT " + pageSize + " OFFSET " + offset))
                .stream()
                .map(view -> new ShareViewItemVO(
                        view.getId(),
                        view.getIp(),
                        view.getUserAgent(),
                        view.getReferer(),
                        toEpochMillis(view.getViewedAt())))
                .toList();
        return new ShareViewPageVO(items, total, current, pageSize);
    }

    /**
     * P-1：来源访问趋势，按域名聚合最近 N 天内每个来源的逐日访问量，缺失日期补 0。
     */
    public ShareSourceTrendVO sourceTrend(String userId, String conversationId, String shareId, int days) {
        requireShare(userId, conversationId, shareId);

        int window = Math.min(Math.max(1, days), MAX_STATS_DAYS);
        LocalDate today = LocalDate.now(ZoneOffset.UTC);
        LocalDateTime since = today.minusDays(window - 1L).atStartOfDay();

        Map<String, Map<String, Long>> merged = new LinkedHashMap<>();
        for (ShareViewRows.SourceDaily row : viewMapper.sourceDaily(shareId, since)) {
            String domain = domainOf(row.getSource());
            long views = row.getViews() == null ? 0 : row.getViews();
            merged.computeIfAbsent(domain, key -> new HashMap<>()).merge(row.getDay(), views, Long::sum);
        }

        List<ShareSourceTrendVO.SourceSeries> sources = merged.entrySet().stream()
                .sorted(Comparator.comparingLong(
                        (Map.Entry<String, Map<String, Long>> entry) -> totalOf(entry.getValue())).reversed())
                .limit(MAX_TREND_SOURCES)
                .map(entry -> {
                    List<ShareSourceTrendVO.DailyViews> series = new ArrayList<>(window);
                    long total = 0;
                    for (int i = window - 1; i >= 0; i--) {
                        String key = today.minusDays(i).toString();
                        long views = entry.getValue().getOrDefault(key, 0L);
                        total += views;
                        series.add(new ShareSourceTrendVO.DailyViews(key, views));
                    }
                    return new ShareSourceTrendVO.SourceSeries(entry.getKey(), total, series);
                })
                .toList();
        return new ShareSourceTrendVO(shareId, window, sources);
    }

    private long totalOf(Map<String, Long> byDay) {
        return byDay.values().stream().mapToLong(Long::longValue).sum();
    }

    /** 明细过滤条件：来源为空表示不过滤；「直接访问」匹配空 Referer。 */
    private LambdaQueryWrapper<ConversationShareView> viewQuery(String shareId, String domain) {
        LambdaQueryWrapper<ConversationShareView> query = Wrappers.<ConversationShareView>lambdaQuery()
                .eq(ConversationShareView::getShareId, shareId);
        if (domain == null) {
            return query;
        }
        if (DIRECT_SOURCE.equals(domain)) {
            return query.and(wrapper -> wrapper.isNull(ConversationShareView::getReferer)
                    .or()
                    .eq(ConversationShareView::getReferer, ""));
        }
        return query.apply("referer LIKE {0}", "%://" + escapeLike(domain) + "%");
    }

    private String normalizeSource(String source) {
        if (!StringUtils.hasText(source)) {
            return null;
        }
        String trimmed = source.trim();
        if (trimmed.length() > SOURCE_MAX) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "来源筛选不能超过 200 个字符");
        }
        return trimmed;
    }

    private String escapeLike(String value) {
        return value.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
    }

    /** Top 5 来源域名：空 Referer 归为「直接访问」，占比按全量明细计算。 */
    private List<ShareStatsVO.SourceStat> topSources(String shareId) {
        Map<String, Long> merged = new LinkedHashMap<>();
        for (ShareViewRows.Source row : viewMapper.sources(shareId)) {
            long views = row.getViews() == null ? 0 : row.getViews();
            merged.merge(domainOf(row.getSource()), views, Long::sum);
        }
        long base = merged.values().stream().mapToLong(Long::longValue).sum();
        return merged.entrySet().stream()
                .sorted(Map.Entry.<String, Long>comparingByValue().reversed())
                .limit(MAX_SOURCES)
                .map(entry -> new ShareStatsVO.SourceStat(
                        entry.getKey(),
                        entry.getValue(),
                        base <= 0 ? 0 : Math.round(entry.getValue() * 1000.0 / base) / 1000.0))
                .toList();
    }

    /** 从 Referer 中取主机名，非法或为空时归为直接访问。 */
    private String domainOf(String referer) {
        if (!StringUtils.hasText(referer)) {
            return DIRECT_SOURCE;
        }
        try {
            String host = URI.create(referer.trim()).getHost();
            return StringUtils.hasText(host) ? host : DIRECT_SOURCE;
        } catch (IllegalArgumentException ex) {
            return DIRECT_SOURCE;
        }
    }

    /** 校验会话归属与分享归属，返回分享记录。 */
    private ConversationShare requireShare(String userId, String conversationId, String shareId) {
        conversationService.requireOwned(userId, conversationId);
        ConversationShare share = shareMapper.selectOne(Wrappers.<ConversationShare>lambdaQuery()
                .eq(ConversationShare::getId, shareId)
                .eq(ConversationShare::getConversationId, conversationId)
                .eq(ConversationShare::getOwnerId, userId));
        if (share == null) {
            throw new BusinessException(ErrorCode.SHARE_NOT_FOUND);
        }
        return share;
    }

    /** 记录一次访问明细，统计失败不影响匿名正文。 */
    private void recordVisit(ConversationShare share, String ip, String userAgent, String referer) {
        try {
            ConversationShareView visit = new ConversationShareView();
            visit.setId(Ulid.generate());
            visit.setShareId(share.getId());
            visit.setToken(share.getToken());
            visit.setIp(truncate(ip, 64));
            visit.setUserAgent(truncate(userAgent, 300));
            visit.setReferer(truncate(referer, 300));
            visit.setVisitor(fingerprint(ip, userAgent));
            visit.setViewedAt(LocalDateTime.now(ZoneOffset.UTC));
            viewMapper.insert(visit);
        } catch (RuntimeException ex) {
            log.warn("分享访问记录失败 shareId={} error={}", share.getId(), ex.getMessage());
        }
    }

    /** 访客指纹：IP + UA 的 SHA-256 前 32 位十六进制，用于独立访客去重。 */
    private String fingerprint(String ip, String userAgent) {
        String raw = (ip == null ? "" : ip) + "|" + (userAgent == null ? "" : userAgent);
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] bytes = digest.digest(raw.getBytes(StandardCharsets.UTF_8));
            StringBuilder builder = new StringBuilder(32);
            for (int i = 0; i < 16; i++) {
                builder.append(String.format("%02x", bytes[i]));
            }
            return builder.toString();
        } catch (NoSuchAlgorithmException ex) {
            return Integer.toHexString(raw.hashCode());
        }
    }

    private String truncate(String value, int max) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.length() <= max ? trimmed : trimmed.substring(0, max);
    }

    private ConversationShare requireActive(String token) {
        if (!StringUtils.hasText(token)) {
            throw new BusinessException(ErrorCode.SHARE_NOT_FOUND);
        }
        ConversationShare share = shareMapper.selectOne(Wrappers.<ConversationShare>lambdaQuery()
                .eq(ConversationShare::getToken, token.trim()));
        if (share == null || Integer.valueOf(1).equals(share.getRevoked())) {
            throw new BusinessException(ErrorCode.SHARE_NOT_FOUND);
        }
        if (share.getExpiresAt() != null
                && share.getExpiresAt().isBefore(LocalDateTime.now(ZoneOffset.UTC))) {
            throw new BusinessException(ErrorCode.SHARE_NOT_FOUND);
        }
        return share;
    }

    private ConversationShareVO toVo(ConversationShare share) {
        boolean revoked = Integer.valueOf(1).equals(share.getRevoked());
        boolean expired = share.getExpiresAt() != null
                && share.getExpiresAt().isBefore(LocalDateTime.now(ZoneOffset.UTC));
        return new ConversationShareVO(
                share.getId(),
                share.getConversationId(),
                share.getToken(),
                URL_PREFIX + share.getToken(),
                share.getTitle(),
                toEpochMillis(share.getExpiresAt()),
                revoked,
                !revoked && !expired,
                share.getViewCount() == null ? 0 : share.getViewCount(),
                toEpochMillis(share.getCreatedAt()));
    }

    private Long toEpochMillis(LocalDateTime value) {
        return value == null ? null : value.toInstant(ZoneOffset.UTC).toEpochMilli();
    }
}
