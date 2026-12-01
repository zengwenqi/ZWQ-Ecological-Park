package com.agenthub.notification;

import com.agenthub.common.api.PageResult;
import com.agenthub.common.error.BusinessException;
import com.agenthub.common.error.ErrorCode;
import com.agenthub.common.util.Ulid;
import com.agenthub.notification.entity.Notification;
import com.agenthub.notification.mapper.NotificationMapper;
import com.agenthub.notification.vo.NotificationVO;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;

/**
 * 站内通知中心，契约见 05 §12.13。
 *
 * <p>业务事件通过 {@code notify*} 方法写入通知；写入失败只记录日志，
 * 绝不向上抛出，避免通知故障影响主流程。</p>
 */
@Service
public class NotificationService {

    private static final Logger log = LoggerFactory.getLogger(NotificationService.class);

    private static final int PAGE_MAX = 50;
    private static final int TITLE_MAX = 120;
    private static final int CONTENT_MAX = 500;
    private static final int LINK_MAX = 200;
    private static final ZoneOffset EAST8 = ZoneOffset.ofHours(8);

    private final NotificationMapper notificationMapper;
    private final NotificationPreferenceService preferenceService;

    public NotificationService(NotificationMapper notificationMapper,
                               NotificationPreferenceService preferenceService) {
        this.notificationMapper = notificationMapper;
        this.preferenceService = preferenceService;
    }

    public PageResult<NotificationVO> list(String userId, String type, boolean unreadOnly, int page, int size) {
        int current = Math.max(1, page);
        int pageSize = Math.min(Math.max(1, size), PAGE_MAX);
        boolean hasType = StringUtils.hasText(type);

        var query = Wrappers.<Notification>lambdaQuery()
                .eq(Notification::getUserId, userId);
        if (hasType) {
            query.eq(Notification::getType, type.trim());
        }
        if (unreadOnly) {
            query.eq(Notification::getReadFlag, 0);
        }
        long total = notificationMapper.selectCount(query);

        query.orderByDesc(Notification::getCreatedAt)
                .orderByDesc(Notification::getId)
                .last("LIMIT " + pageSize + " OFFSET " + (long) (current - 1) * pageSize);
        List<NotificationVO> items = notificationMapper.selectList(query).stream()
                .map(this::toVo)
                .toList();
        return new PageResult<>(items, total, current, pageSize);
    }

    public long unreadCount(String userId) {
        return notificationMapper.selectCount(Wrappers.<Notification>lambdaQuery()
                .eq(Notification::getUserId, userId)
                .eq(Notification::getReadFlag, 0));
    }

    public NotificationVO markRead(String userId, String notificationId) {
        Notification notification = requireOwned(userId, notificationId);
        if (!Integer.valueOf(1).equals(notification.getReadFlag())) {
            LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
            notificationMapper.update(null, Wrappers.<Notification>lambdaUpdate()
                    .set(Notification::getReadFlag, 1)
                    .set(Notification::getReadAt, now)
                    .eq(Notification::getId, notification.getId())
                    .eq(Notification::getUserId, userId));
            notification.setReadFlag(1);
            notification.setReadAt(now);
        }
        return toVo(notification);
    }

    public int markAllRead(String userId) {
        return notificationMapper.update(null, Wrappers.<Notification>lambdaUpdate()
                .set(Notification::getReadFlag, 1)
                .set(Notification::getReadAt, LocalDateTime.now(ZoneOffset.UTC))
                .eq(Notification::getUserId, userId)
                .eq(Notification::getReadFlag, 0));
    }

    /** 批量标记已读，只影响本人且未读的通知，返回实际更新条数。 */
    public int markReadBatch(String userId, List<String> ids) {
        List<String> targets = normalizeIds(ids);
        if (targets.isEmpty()) {
            return 0;
        }
        return notificationMapper.update(null, Wrappers.<Notification>lambdaUpdate()
                .set(Notification::getReadFlag, 1)
                .set(Notification::getReadAt, LocalDateTime.now(ZoneOffset.UTC))
                .eq(Notification::getUserId, userId)
                .eq(Notification::getReadFlag, 0)
                .in(Notification::getId, targets));
    }

    /** 批量逻辑删除本人通知，返回实际更新条数。 */
    public int deleteBatch(String userId, List<String> ids) {
        List<String> targets = normalizeIds(ids);
        if (targets.isEmpty()) {
            return 0;
        }
        return notificationMapper.update(null, Wrappers.<Notification>lambdaUpdate()
                .set(Notification::getDeleted, 1)
                .eq(Notification::getUserId, userId)
                .in(Notification::getId, targets));
    }

    public void delete(String userId, String notificationId) {
        Notification notification = requireOwned(userId, notificationId);
        notificationMapper.update(null, Wrappers.<Notification>lambdaUpdate()
                .set(Notification::getDeleted, 1)
                .eq(Notification::getId, notification.getId())
                .eq(Notification::getUserId, userId));
    }

    /** 按类型清空本人通知，返回实际删除条数。 */
    public int deleteByType(String userId, String type) {
        String target = type == null ? "" : type.trim();
        if (!StringUtils.hasText(target)) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "通知类型不能为空");
        }
        return notificationMapper.update(null, Wrappers.<Notification>lambdaUpdate()
                .set(Notification::getDeleted, 1)
                .eq(Notification::getUserId, userId)
                .eq(Notification::getType, target));
    }

    /**
     * 通用写入入口，供其他业务模块调用；所有异常内部消化。
     */
    public void notify(String userId, String type, String level, String title, String content, String link) {
        if (!StringUtils.hasText(userId)) {
            return;
        }
        try {
            if (!preferenceService.isInAppEnabled(userId, type)) {
                return;
            }
            if (preferenceService.isInDnd(userId, type)) {
                return;
            }
            LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
            Notification notification = new Notification();
            notification.setId(Ulid.generate());
            notification.setUserId(userId);
            notification.setType(type);
            notification.setLevel(level);
            notification.setTitle(truncate(title, TITLE_MAX));
            notification.setContent(truncate(content, CONTENT_MAX));
            notification.setLink(truncate(link, LINK_MAX));
            notification.setReadFlag(0);
            notification.setCreatedAt(now);
            notification.setDeleted(0);
            notificationMapper.insert(notification);
        } catch (RuntimeException ex) {
            log.warn("通知写入失败 userId={} type={} error={}", userId, type, ex.getMessage());
        }
    }

    /** 配额用尽每天只提醒一次，避免连续请求产生重复通知。 */
    public void notifyQuotaExhausted(String userId, int dailyQuota) {
        try {
            LocalDateTime dayStart = LocalDate.now(EAST8).atStartOfDay().minusHours(8);
            Long existing = notificationMapper.selectCount(Wrappers.<Notification>lambdaQuery()
                    .eq(Notification::getUserId, userId)
                    .eq(Notification::getType, Notification.TYPE_QUOTA)
                    .ge(Notification::getCreatedAt, dayStart));
            if (existing != null && existing > 0) {
                return;
            }
        } catch (RuntimeException ex) {
            log.debug("配额通知去重查询失败 userId={}", userId);
        }
        notify(userId, Notification.TYPE_QUOTA, Notification.LEVEL_WARNING,
                "今日配额已用尽", "今日可用额度 " + dailyQuota + " tokens 已用完，明日 00:00 自动恢复。",
                "/settings");
    }

    /** N-2：用量达到 80% 时提前提醒，调用方按日去重。 */
    public void notifyQuotaWarning(String userId, long used, int dailyQuota) {
        int percent = dailyQuota <= 0 ? 0 : (int) Math.min(100, Math.round(used * 100.0 / dailyQuota));
        notify(userId, Notification.TYPE_QUOTA, Notification.LEVEL_WARNING,
                "今日配额即将用尽",
                "已使用 " + percent + "%（" + used + " / " + dailyQuota + " tokens），请合理安排剩余用量。",
                "/settings");
    }

    public void notifyPasswordReset(String userId) {
        notify(userId, Notification.TYPE_SECURITY, Notification.LEVEL_WARNING,
                "密码已重置", "你的账号密码刚刚通过重置链接完成修改，如非本人操作请立即联系管理员。",
                "/settings");
    }

    public void notifyEvalCompleted(String userId, String runId, int total, int succeeded, int failed) {
        notify(userId, Notification.TYPE_EVAL, Notification.LEVEL_SUCCESS,
                "评测运行完成", "共 " + total + " 条用例，成功 " + succeeded + " 条，失败 " + failed + " 条。",
                "/eval/runs/" + runId);
    }

    public void notifyWorkflowFinished(String userId, String runId, boolean success, String message) {
        if (success) {
            notify(userId, Notification.TYPE_WORKFLOW, Notification.LEVEL_SUCCESS,
                    "工作流运行成功", "运行 " + runId + " 已全部执行完成。", "/workflow");
            return;
        }
        String detail = StringUtils.hasText(message) ? "：" + truncate(message, 160) : "";
        notify(userId, Notification.TYPE_WORKFLOW, Notification.LEVEL_ERROR,
                "工作流运行失败", "运行 " + runId + " 执行失败" + detail, "/workflow");
    }

    /** 批量操作入参归一化：去空白、去重，超过 100 条直接拒绝。 */
    private List<String> normalizeIds(List<String> ids) {
        if (ids == null || ids.isEmpty()) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "通知 ID 不能为空");
        }
        List<String> targets = ids.stream()
                .filter(StringUtils::hasText)
                .map(String::trim)
                .distinct()
                .toList();
        if (targets.isEmpty()) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "通知 ID 不能为空");
        }
        if (targets.size() > 100) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "单次最多处理 100 条通知");
        }
        return targets;
    }

    private Notification requireOwned(String userId, String notificationId) {
        if (!StringUtils.hasText(notificationId)) {
            throw new BusinessException(ErrorCode.NOTIFICATION_NOT_FOUND);
        }
        Notification notification = notificationMapper.selectOne(Wrappers.<Notification>lambdaQuery()
                .eq(Notification::getId, notificationId)
                .eq(Notification::getUserId, userId));
        if (notification == null) {
            throw new BusinessException(ErrorCode.NOTIFICATION_NOT_FOUND);
        }
        return notification;
    }

    private NotificationVO toVo(Notification notification) {
        return new NotificationVO(
                notification.getId(),
                notification.getType(),
                notification.getLevel(),
                notification.getTitle(),
                notification.getContent(),
                notification.getLink(),
                Integer.valueOf(1).equals(notification.getReadFlag()),
                toEpochMillis(notification.getCreatedAt()),
                toEpochMillis(notification.getReadAt()));
    }

    private Long toEpochMillis(LocalDateTime value) {
        return value == null ? null : value.toInstant(ZoneOffset.UTC).toEpochMilli();
    }

    private String truncate(String value, int max) {
        if (value == null) {
            return null;
        }
        return value.length() <= max ? value : value.substring(0, max);
    }
}
