package com.agenthub.notification;

import com.agenthub.common.error.BusinessException;
import com.agenthub.common.error.ErrorCode;
import com.agenthub.common.util.Ulid;
import com.agenthub.notification.dto.UpdateNotificationPreferencesRequest;
import com.agenthub.notification.entity.Notification;
import com.agenthub.notification.entity.NotificationPreference;
import com.agenthub.notification.mapper.NotificationPreferenceMapper;
import com.agenthub.notification.vo.NotificationPreferenceVO;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * 通知偏好：按类型控制站内通知是否落库，并支持免打扰时段。
 *
 * <p>账号安全类通知不可关闭，也不受免打扰影响。</p>
 */
@Service
public class NotificationPreferenceService {

    /** 与契约中的通知类型保持一致 */
    public static final List<String> SUPPORTED_TYPES = List.of(
            Notification.TYPE_QUOTA,
            Notification.TYPE_SECURITY,
            Notification.TYPE_EVAL,
            Notification.TYPE_WORKFLOW,
            Notification.TYPE_SYSTEM,
            Notification.TYPE_TOOL);

    private static final ZoneOffset EAST8 = ZoneOffset.ofHours(8);
    private static final Pattern TIME_PATTERN = Pattern.compile("^([01]\\d|2[0-3]):[0-5]\\d$");
    private static final DateTimeFormatter TIME_FORMATTER = DateTimeFormatter.ofPattern("HH:mm");

    private final NotificationPreferenceMapper preferenceMapper;

    public NotificationPreferenceService(NotificationPreferenceMapper preferenceMapper) {
        this.preferenceMapper = preferenceMapper;
    }

    public List<NotificationPreferenceVO> list(String userId) {
        Map<String, NotificationPreference> stored = new HashMap<>();
        preferenceMapper.selectList(Wrappers.<NotificationPreference>lambdaQuery()
                        .eq(NotificationPreference::getUserId, userId))
                .forEach(row -> stored.put(row.getType(), row));
        return SUPPORTED_TYPES.stream()
                .map(type -> toVo(type, stored.get(type)))
                .toList();
    }

    @Transactional
    public List<NotificationPreferenceVO> update(String userId,
                                                 UpdateNotificationPreferencesRequest request) {
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        for (UpdateNotificationPreferencesRequest.Item item : request.items()) {
            String type = item.type() == null ? "" : item.type().trim();
            if (!SUPPORTED_TYPES.contains(type)) {
                throw new BusinessException(ErrorCode.BAD_REQUEST, "不支持的通知类型：" + type);
            }
            boolean security = Notification.TYPE_SECURITY.equals(type);
            boolean enabled = security || Boolean.TRUE.equals(item.inApp());
            boolean dndEnabled = !security && Boolean.TRUE.equals(item.dndEnabled());
            String dndStart = null;
            String dndEnd = null;
            if (dndEnabled) {
                dndStart = requireTime(item.dndStart(), "免打扰开始时间");
                dndEnd = requireTime(item.dndEnd(), "免打扰结束时间");
            }

            NotificationPreference existing = preferenceMapper.selectOne(
                    Wrappers.<NotificationPreference>lambdaQuery()
                            .eq(NotificationPreference::getUserId, userId)
                            .eq(NotificationPreference::getType, type));
            if (existing == null) {
                NotificationPreference preference = new NotificationPreference();
                preference.setId(Ulid.generate());
                preference.setUserId(userId);
                preference.setType(type);
                preference.setInApp(enabled ? 1 : 0);
                preference.setDndEnabled(dndEnabled ? 1 : 0);
                preference.setDndStart(dndStart);
                preference.setDndEnd(dndEnd);
                preference.setUpdatedAt(now);
                preferenceMapper.insert(preference);
            } else {
                preferenceMapper.update(null, Wrappers.<NotificationPreference>lambdaUpdate()
                        .set(NotificationPreference::getInApp, enabled ? 1 : 0)
                        .set(NotificationPreference::getDndEnabled, dndEnabled ? 1 : 0)
                        .set(NotificationPreference::getDndStart, dndStart)
                        .set(NotificationPreference::getDndEnd, dndEnd)
                        .set(NotificationPreference::getUpdatedAt, now)
                        .eq(NotificationPreference::getId, existing.getId()));
            }
        }
        return list(userId);
    }

    /**
     * 判断某类通知是否应写入站内；无记录或查询失败时按开启处理，避免漏发。
     */
    public boolean isInAppEnabled(String userId, String type) {
        if (Notification.TYPE_SECURITY.equals(type)) {
            return true;
        }
        if (!SUPPORTED_TYPES.contains(type)) {
            return true;
        }
        NotificationPreference row = find(userId, type);
        return row == null || row.getInApp() == null || row.getInApp() == 1;
    }

    /**
     * 判断当前时刻是否处于该类通知的免打扰时段；安全类通知永不静默。
     */
    public boolean isInDnd(String userId, String type) {
        return isInDnd(userId, type, LocalTime.now(EAST8));
    }

    /** 便于测试的确定时刻版本，{@code now} 为东八区本地时间。 */
    public boolean isInDnd(String userId, String type, LocalTime now) {
        if (Notification.TYPE_SECURITY.equals(type) || !SUPPORTED_TYPES.contains(type)) {
            return false;
        }
        try {
            NotificationPreference row = find(userId, type);
            if (row == null || row.getDndEnabled() == null || row.getDndEnabled() != 1) {
                return false;
            }
            LocalTime start = parseTime(row.getDndStart());
            LocalTime end = parseTime(row.getDndEnd());
            if (start == null || end == null || start.equals(end)) {
                return false;
            }
            if (start.isBefore(end)) {
                return !now.isBefore(start) && now.isBefore(end);
            }
            // 跨零点：22:00-08:00 视为 start 之后或 end 之前
            return !now.isBefore(start) || now.isBefore(end);
        } catch (RuntimeException ex) {
            return false;
        }
    }

    private NotificationPreference find(String userId, String type) {
        return preferenceMapper.selectOne(Wrappers.<NotificationPreference>lambdaQuery()
                .eq(NotificationPreference::getUserId, userId)
                .eq(NotificationPreference::getType, type)
                .last("limit 1"));
    }

    private String requireTime(String raw, String field) {
        String value = raw == null ? "" : raw.trim();
        if (!TIME_PATTERN.matcher(value).matches()) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, field + "需为 HH:mm 格式");
        }
        return value;
    }

    private LocalTime parseTime(String raw) {
        if (!StringUtils.hasText(raw) || !TIME_PATTERN.matcher(raw).matches()) {
            return null;
        }
        try {
            return LocalTime.parse(raw, TIME_FORMATTER);
        } catch (DateTimeParseException ex) {
            return null;
        }
    }

    private NotificationPreferenceVO toVo(String type, NotificationPreference row) {
        boolean locked = Notification.TYPE_SECURITY.equals(type);
        boolean inApp = locked || row == null || row.getInApp() == null || row.getInApp() == 1;
        boolean dndEnabled = !locked && row != null && row.getDndEnabled() != null && row.getDndEnabled() == 1;
        return new NotificationPreferenceVO(type, inApp, locked, dndEnabled,
                dndEnabled ? row.getDndStart() : null,
                dndEnabled ? row.getDndEnd() : null);
    }
}
