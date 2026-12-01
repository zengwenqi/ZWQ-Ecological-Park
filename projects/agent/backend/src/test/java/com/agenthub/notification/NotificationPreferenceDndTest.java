package com.agenthub.notification;

import com.agenthub.notification.entity.Notification;
import com.agenthub.notification.entity.NotificationPreference;
import com.agenthub.notification.mapper.NotificationPreferenceMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.LocalTime;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 通知免打扰时段判定用例，覆盖同日区间、跨零点区间与安全类豁免。
 */
class NotificationPreferenceDndTest {

    private final NotificationPreferenceMapper mapper = mock(NotificationPreferenceMapper.class);
    private final NotificationPreferenceService service = new NotificationPreferenceService(mapper);

    @BeforeEach
    void setUp() {
        when(mapper.selectOne(any())).thenReturn(null);
    }

    @Test
    void sameDayWindowShouldMatchInsideOnly() {
        when(mapper.selectOne(any())).thenReturn(row(Notification.TYPE_EVAL, 1, "09:00", "18:00"));

        assertTrue(service.isInDnd("u1", Notification.TYPE_EVAL, LocalTime.of(10, 0)));
        assertFalse(service.isInDnd("u1", Notification.TYPE_EVAL, LocalTime.of(8, 30)));
        assertFalse(service.isInDnd("u1", Notification.TYPE_EVAL, LocalTime.of(18, 0)));
    }

    @Test
    void overnightWindowShouldWrapMidnight() {
        when(mapper.selectOne(any())).thenReturn(row(Notification.TYPE_WORKFLOW, 1, "22:00", "08:00"));

        assertTrue(service.isInDnd("u1", Notification.TYPE_WORKFLOW, LocalTime.of(23, 30)));
        assertTrue(service.isInDnd("u1", Notification.TYPE_WORKFLOW, LocalTime.of(7, 59)));
        assertFalse(service.isInDnd("u1", Notification.TYPE_WORKFLOW, LocalTime.of(12, 0)));
    }

    @Test
    void securityTypeShouldNeverBeMuted() {
        when(mapper.selectOne(any())).thenReturn(row(Notification.TYPE_SECURITY, 1, "00:00", "23:59"));

        assertFalse(service.isInDnd("u1", Notification.TYPE_SECURITY, LocalTime.of(3, 0)));
    }

    @Test
    void disabledOrEmptyWindowShouldNotMute() {
        NotificationPreference disabled = row(Notification.TYPE_SYSTEM, 0, "09:00", "18:00");
        when(mapper.selectOne(any())).thenReturn(disabled);
        assertFalse(service.isInDnd("u1", Notification.TYPE_SYSTEM, LocalTime.of(10, 0)));

        NotificationPreference empty = row(Notification.TYPE_SYSTEM, 1, "09:00", "09:00");
        when(mapper.selectOne(any())).thenReturn(empty);
        assertFalse(service.isInDnd("u1", Notification.TYPE_SYSTEM, LocalTime.of(9, 0)));
    }

    private NotificationPreference row(String type, int dndEnabled, String start, String end) {
        NotificationPreference row = new NotificationPreference();
        row.setId("p-" + type);
        row.setUserId("u1");
        row.setType(type);
        row.setInApp(1);
        row.setDndEnabled(dndEnabled);
        row.setDndStart(start);
        row.setDndEnd(end);
        return row;
    }
}
