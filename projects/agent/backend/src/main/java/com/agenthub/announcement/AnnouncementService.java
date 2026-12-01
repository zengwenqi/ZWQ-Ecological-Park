package com.agenthub.announcement;

import com.agenthub.announcement.dto.CreateAnnouncementRequest;
import com.agenthub.announcement.entity.AnnouncementRead;
import com.agenthub.announcement.entity.SystemAnnouncement;
import com.agenthub.announcement.mapper.AnnouncementReadMapper;
import com.agenthub.announcement.mapper.SystemAnnouncementMapper;
import com.agenthub.announcement.vo.AnnouncementReadStatsVO;
import com.agenthub.announcement.vo.AnnouncementVO;
import com.agenthub.common.api.PageResult;
import com.agenthub.common.error.BusinessException;
import com.agenthub.common.error.ErrorCode;
import com.agenthub.common.util.Ulid;
import com.agenthub.notification.NotificationService;
import com.agenthub.user.entity.User;
import com.agenthub.user.mapper.UserMapper;
import com.agenthub.user.service.UserService;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Set;

/**
 * 系统公告：支持草稿、定时发布与置顶，发布后全员可见并写入站内通知。
 *
 * <p>定时公告由 {@link AnnouncementPublishJob} 每分钟扫描到点发布，发布动作幂等。</p>
 */
@Service
public class AnnouncementService {

    private static final Logger log = LoggerFactory.getLogger(AnnouncementService.class);

    public static final String STATUS_DRAFT = "draft";
    public static final String STATUS_SCHEDULED = "scheduled";
    public static final String STATUS_PUBLISHED = "published";

    private static final int PAGE_MAX = 50;
    private static final int ACTIVE_LIMIT = 5;
    private static final int PUBLISH_BATCH = 20;
    private static final int STATUS_ACTIVE = 1;
    private static final Set<String> LEVELS = Set.of("info", "success", "warning", "error");
    private static final Set<String> STATUSES = Set.of(STATUS_DRAFT, STATUS_SCHEDULED, STATUS_PUBLISHED);

    private final SystemAnnouncementMapper announcementMapper;
    private final AnnouncementReadMapper announcementReadMapper;
    private final UserMapper userMapper;
    private final UserService userService;
    private final NotificationService notificationService;

    public AnnouncementService(SystemAnnouncementMapper announcementMapper,
                               AnnouncementReadMapper announcementReadMapper,
                               UserMapper userMapper,
                               UserService userService,
                               NotificationService notificationService) {
        this.announcementMapper = announcementMapper;
        this.announcementReadMapper = announcementReadMapper;
        this.userMapper = userMapper;
        this.userService = userService;
        this.notificationService = notificationService;
    }

    /** 当前有效公告，置顶优先，最多 5 条；附带当前用户的已读状态。 */
    public List<AnnouncementVO> listActive(String userId) {
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        List<SystemAnnouncement> rows = announcementMapper.selectList(Wrappers.<SystemAnnouncement>lambdaQuery()
                .le(SystemAnnouncement::getCreatedAt, now)
                .and(wrapper -> wrapper.eq(SystemAnnouncement::getStatus, STATUS_PUBLISHED)
                        .or(scheduled -> scheduled.eq(SystemAnnouncement::getStatus, STATUS_SCHEDULED)
                                .le(SystemAnnouncement::getPublishAt, now)))
                .and(wrapper -> wrapper.isNull(SystemAnnouncement::getExpiresAt)
                        .or()
                        .gt(SystemAnnouncement::getExpiresAt, now))
                .last("ORDER BY pinned DESC, COALESCE(publish_at, created_at) DESC, id DESC LIMIT "
                        + ACTIVE_LIMIT));
        if (rows.isEmpty()) {
            return List.of();
        }
        Set<String> readIds = readAnnouncementIds(userId,
                rows.stream().map(SystemAnnouncement::getId).toList());
        return rows.stream()
                .map(row -> toVo(row, readIds.contains(row.getId())))
                .toList();
    }

    /** 当前用户未读的有效公告数量。 */
    public long unreadCount(String userId) {
        return listActive(userId).stream()
                .filter(item -> !Boolean.TRUE.equals(item.read()))
                .count();
    }

    /** 标记单条公告已读，重复标记幂等。 */
    @Transactional
    public void markRead(String userId, String announcementId) {
        SystemAnnouncement announcement = requireAnnouncement(announcementId);
        insertReadIfAbsent(userId, announcement.getId());
    }

    /** 标记全部有效公告已读，返回本次新增的已读条数。 */
    @Transactional
    public int markAllRead(String userId) {
        List<SystemAnnouncement> active = announcementMapper.selectList(
                Wrappers.<SystemAnnouncement>lambdaQuery()
                        .eq(SystemAnnouncement::getStatus, STATUS_PUBLISHED)
                        .and(wrapper -> wrapper.isNull(SystemAnnouncement::getExpiresAt)
                                .or()
                                .gt(SystemAnnouncement::getExpiresAt, LocalDateTime.now(ZoneOffset.UTC))));
        int created = 0;
        for (SystemAnnouncement announcement : active) {
            if (insertReadIfAbsent(userId, announcement.getId())) {
                created++;
            }
        }
        return created;
    }

    /** 管理端阅读统计：已读人数 / 当前有效用户数。 */
    public AnnouncementReadStatsVO readStats(String announcementId) {
        SystemAnnouncement announcement = requireAnnouncement(announcementId);
        long readCount = announcementReadMapper.selectCount(Wrappers.<AnnouncementRead>lambdaQuery()
                .eq(AnnouncementRead::getAnnouncementId, announcement.getId()));
        long totalUsers = userMapper.selectCount(Wrappers.<User>lambdaQuery()
                .eq(User::getStatus, STATUS_ACTIVE));
        return new AnnouncementReadStatsVO(announcement.getId(), readCount, totalUsers);
    }

    private Set<String> readAnnouncementIds(String userId, List<String> announcementIds) {
        if (!StringUtils.hasText(userId) || announcementIds.isEmpty()) {
            return Set.of();
        }
        return announcementReadMapper.selectList(Wrappers.<AnnouncementRead>lambdaQuery()
                        .select(AnnouncementRead::getAnnouncementId)
                        .eq(AnnouncementRead::getUserId, userId)
                        .in(AnnouncementRead::getAnnouncementId, announcementIds))
                .stream()
                .map(AnnouncementRead::getAnnouncementId)
                .collect(java.util.stream.Collectors.toSet());
    }

    private boolean insertReadIfAbsent(String userId, String announcementId) {
        long existing = announcementReadMapper.selectCount(Wrappers.<AnnouncementRead>lambdaQuery()
                .eq(AnnouncementRead::getUserId, userId)
                .eq(AnnouncementRead::getAnnouncementId, announcementId));
        if (existing > 0) {
            return false;
        }
        AnnouncementRead read = new AnnouncementRead();
        read.setId(Ulid.generate());
        read.setAnnouncementId(announcementId);
        read.setUserId(userId);
        read.setReadAt(LocalDateTime.now(ZoneOffset.UTC));
        try {
            announcementReadMapper.insert(read);
            return true;
        } catch (RuntimeException ex) {
            // 并发重复标记由唯一键兜底，视为已读
            log.debug("公告已读重复写入 announcementId={} userId={}", announcementId, userId);
            return false;
        }
    }

    public PageResult<AnnouncementVO> adminList(String status, int page, int size) {
        int current = Math.max(1, page);
        int pageSize = Math.min(Math.max(1, size), PAGE_MAX);
        String filter = StringUtils.hasText(status) ? status.trim() : null;
        if (filter != null && !STATUSES.contains(filter)) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "公告状态不合法：" + filter);
        }

        var countQuery = Wrappers.<SystemAnnouncement>lambdaQuery();
        if (filter != null) {
            countQuery.eq(SystemAnnouncement::getStatus, filter);
        }
        long total = announcementMapper.selectCount(countQuery);

        var listQuery = Wrappers.<SystemAnnouncement>lambdaQuery();
        if (filter != null) {
            listQuery.eq(SystemAnnouncement::getStatus, filter);
        }
        List<AnnouncementVO> items = announcementMapper.selectList(listQuery
                        .last("ORDER BY pinned DESC, created_at DESC, id DESC LIMIT " + pageSize
                                + " OFFSET " + (long) (current - 1) * pageSize))
                .stream()
                .map(row -> toVo(row, null))
                .toList();
        return new PageResult<>(items, total, current, pageSize);
    }

    @Transactional
    public AnnouncementVO create(String publisherId, CreateAnnouncementRequest request) {
        String title = request.title() == null ? "" : request.title().trim();
        String content = request.content() == null ? "" : request.content().trim();
        if (title.isEmpty() || content.isEmpty()) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "公告标题与正文不能为空");
        }
        String level = StringUtils.hasText(request.level()) ? request.level().trim() : "info";
        if (!LEVELS.contains(level)) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "公告级别不合法：" + level);
        }
        String status = StringUtils.hasText(request.status()) ? request.status().trim() : STATUS_PUBLISHED;
        if (!STATUSES.contains(status)) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "公告状态不合法：" + status);
        }

        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        LocalDateTime publishAt = resolvePublishAt(status, request.publishAt(), now);
        LocalDateTime expiresAt = resolveExpiresAt(request.expiresAt(), now, publishAt);

        User publisher = userService.findById(publisherId);
        String publisherName = publisher == null ? "管理员"
                : StringUtils.hasText(publisher.getNickname()) ? publisher.getNickname() : publisher.getUsername();

        SystemAnnouncement announcement = new SystemAnnouncement();
        announcement.setId(Ulid.generate());
        announcement.setTitle(title);
        announcement.setContent(content);
        announcement.setLevel(level);
        announcement.setStatus(status);
        announcement.setPinned(Boolean.TRUE.equals(request.pinned()) ? 1 : 0);
        announcement.setPublisherId(publisherId);
        announcement.setPublisherName(publisherName);
        announcement.setPublishAt(publishAt);
        announcement.setExpiresAt(expiresAt);
        announcement.setCreatedAt(now);
        announcement.setDeleted(0);
        announcementMapper.insert(announcement);

        if (STATUS_PUBLISHED.equals(status)) {
            broadcast(announcement);
        }
        return toVo(announcement, null);
    }

    /** 立即发布草稿或定时公告；已发布时直接返回，保持幂等。 */
    @Transactional
    public AnnouncementVO publish(String id) {
        SystemAnnouncement announcement = requireAnnouncement(id);
        if (STATUS_PUBLISHED.equals(announcement.getStatus())) {
            return toVo(announcement, null);
        }
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        announcementMapper.update(null, Wrappers.<SystemAnnouncement>lambdaUpdate()
                .set(SystemAnnouncement::getStatus, STATUS_PUBLISHED)
                .set(SystemAnnouncement::getPublishAt, now)
                .eq(SystemAnnouncement::getId, id)
                .ne(SystemAnnouncement::getStatus, STATUS_PUBLISHED));
        announcement.setStatus(STATUS_PUBLISHED);
        announcement.setPublishAt(now);
        broadcast(announcement);
        return toVo(announcement, null);
    }

    /** 扫描到点的定时公告并发布，返回实际发布条数。 */
    public int publishDue() {
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        List<SystemAnnouncement> due = announcementMapper.selectList(Wrappers.<SystemAnnouncement>lambdaQuery()
                .eq(SystemAnnouncement::getStatus, STATUS_SCHEDULED)
                .le(SystemAnnouncement::getPublishAt, now)
                .last("ORDER BY publish_at ASC LIMIT " + PUBLISH_BATCH));
        int published = 0;
        for (SystemAnnouncement announcement : due) {
            try {
                int updated = announcementMapper.update(null, Wrappers.<SystemAnnouncement>lambdaUpdate()
                        .set(SystemAnnouncement::getStatus, STATUS_PUBLISHED)
                        .eq(SystemAnnouncement::getId, announcement.getId())
                        .eq(SystemAnnouncement::getStatus, STATUS_SCHEDULED));
                if (updated == 0) {
                    continue;
                }
                announcement.setStatus(STATUS_PUBLISHED);
                broadcast(announcement);
                published++;
            } catch (RuntimeException ex) {
                log.warn("定时公告发布失败 id={} error={}", announcement.getId(), ex.getMessage());
            }
        }
        return published;
    }

    public void delete(String id) {
        SystemAnnouncement announcement = requireAnnouncement(id);
        announcementMapper.update(null, Wrappers.<SystemAnnouncement>lambdaUpdate()
                .set(SystemAnnouncement::getDeleted, 1)
                .eq(SystemAnnouncement::getId, announcement.getId()));
    }

    private SystemAnnouncement requireAnnouncement(String id) {
        if (!StringUtils.hasText(id)) {
            throw new BusinessException(ErrorCode.ANNOUNCEMENT_NOT_FOUND);
        }
        SystemAnnouncement announcement = announcementMapper.selectById(id);
        if (announcement == null) {
            throw new BusinessException(ErrorCode.ANNOUNCEMENT_NOT_FOUND);
        }
        return announcement;
    }

    /** published 立即生效；scheduled 必须给出未来时间；draft 不设发布时间。 */
    private LocalDateTime resolvePublishAt(String status, Long rawPublishAt, LocalDateTime now) {
        if (STATUS_DRAFT.equals(status)) {
            return null;
        }
        if (STATUS_PUBLISHED.equals(status)) {
            return now;
        }
        if (rawPublishAt == null) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "定时发布必须指定发布时间");
        }
        LocalDateTime publishAt = LocalDateTime.ofInstant(Instant.ofEpochMilli(rawPublishAt), ZoneOffset.UTC);
        if (!publishAt.isAfter(now)) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "定时发布时间必须晚于当前时间");
        }
        return publishAt;
    }

    private LocalDateTime resolveExpiresAt(Long raw, LocalDateTime now, LocalDateTime publishAt) {
        if (raw == null) {
            return null;
        }
        LocalDateTime expiresAt = LocalDateTime.ofInstant(Instant.ofEpochMilli(raw), ZoneOffset.UTC);
        if (!expiresAt.isAfter(now)) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "过期时间必须晚于当前时间");
        }
        if (publishAt != null && !expiresAt.isAfter(publishAt)) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "过期时间必须晚于发布时间");
        }
        return expiresAt;
    }

    /** 全员推送站内通知；单个用户失败不影响公告本身。 */
    private void broadcast(SystemAnnouncement announcement) {
        try {
            List<User> users = userMapper.selectList(Wrappers.<User>lambdaQuery()
                    .eq(User::getStatus, STATUS_ACTIVE));
            for (User user : users) {
                notificationService.notify(user.getId(), com.agenthub.notification.entity.Notification.TYPE_SYSTEM,
                        announcement.getLevel(), "公告：" + announcement.getTitle(),
                        announcement.getContent(), "/notifications");
            }
        } catch (RuntimeException ex) {
            log.warn("公告通知广播失败 announcementId={} error={}", announcement.getId(), ex.getMessage());
        }
    }

    private AnnouncementVO toVo(SystemAnnouncement announcement, Boolean read) {
        return new AnnouncementVO(
                announcement.getId(),
                announcement.getTitle(),
                announcement.getContent(),
                announcement.getLevel(),
                announcement.getStatus() == null ? STATUS_PUBLISHED : announcement.getStatus(),
                announcement.getPinned() != null && announcement.getPinned() == 1,
                announcement.getPublisherName(),
                toEpochMillis(announcement.getPublishAt()),
                toEpochMillis(announcement.getCreatedAt()),
                toEpochMillis(announcement.getExpiresAt()),
                read);
    }

    private Long toEpochMillis(LocalDateTime value) {
        return value == null ? null : value.toInstant(ZoneOffset.UTC).toEpochMilli();
    }
}
