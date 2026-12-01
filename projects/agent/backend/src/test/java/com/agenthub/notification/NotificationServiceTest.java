package com.agenthub.notification;

import com.agenthub.notification.entity.Notification;
import com.agenthub.notification.mapper.NotificationMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 通知写入与去重规则用例。
 */
class NotificationServiceTest {

    private final NotificationMapper mapper = mock(NotificationMapper.class);
    private final NotificationPreferenceService preferenceService = mock(NotificationPreferenceService.class);
    private final NotificationService service = new NotificationService(mapper, preferenceService);

    @BeforeEach
    void setUp() {
        when(preferenceService.isInAppEnabled(anyString(), anyString())).thenReturn(true);
    }

    @Test
    void quotaNoticeShouldBeSkippedWhenAlreadyNotifiedToday() {
        when(mapper.selectCount(any())).thenReturn(1L);

        service.notifyQuotaExhausted("user-1", 1000);

        verify(mapper, never()).insert(any(Notification.class));
    }

    @Test
    void quotaNoticeShouldBeInsertedOncePerDay() {
        when(mapper.selectCount(any())).thenReturn(0L);

        service.notifyQuotaExhausted("user-1", 1000);

        ArgumentCaptor<Notification> captor = ArgumentCaptor.forClass(Notification.class);
        verify(mapper).insert(captor.capture());
        Notification saved = captor.getValue();
        assertEquals(Notification.TYPE_QUOTA, saved.getType());
        assertEquals(Notification.LEVEL_WARNING, saved.getLevel());
        assertEquals(0, saved.getReadFlag());
        assertTrue(saved.getTitle().contains("配额"));
    }

    @Test
    void insertFailureShouldNotBreakBusinessFlow() {
        when(mapper.insert(any(Notification.class))).thenThrow(new RuntimeException("db down"));

        service.notify("user-1", Notification.TYPE_SYSTEM, Notification.LEVEL_INFO, "标题", "正文", null);

        verify(mapper).insert(any(Notification.class));
    }

    @Test
    void disabledPreferenceShouldSkipInsert() {
        when(preferenceService.isInAppEnabled("user-1", Notification.TYPE_EVAL)).thenReturn(false);

        service.notify("user-1", Notification.TYPE_EVAL, Notification.LEVEL_INFO, "评测完成", "正文", "/eval");

        verify(mapper, never()).insert(any(Notification.class));
    }
}
