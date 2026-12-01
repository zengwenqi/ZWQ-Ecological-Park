package com.agenthub.system;

import com.agenthub.notification.NotificationService;
import com.agenthub.system.entity.SystemCheckRecord;
import com.agenthub.system.mapper.SystemCheckRecordMapper;
import com.agenthub.system.vo.SystemCheckRecordVO;
import com.agenthub.system.vo.SystemSelfCheckVO;
import com.agenthub.user.service.UserService;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

/**
 * 系统自检历史落库、阈值判定与告警去重通知用例，契约见 05 §12.22。
 */
class SystemCheckHistoryServiceTest {

    private final SystemCheckRecordMapper recordMapper = mock(SystemCheckRecordMapper.class);
    private final UserService userService = mock(UserService.class);
    private final NotificationService notificationService = mock(NotificationService.class);
    private final SystemAlertSettingService alertSettingService = mock(SystemAlertSettingService.class);
    private final SystemCheckHistoryService service =
            new SystemCheckHistoryService(recordMapper, userService, notificationService, alertSettingService);

    @BeforeAll
    static void initTableInfo() {
        MapperBuilderAssistant assistant = new MapperBuilderAssistant(new MybatisConfiguration(), "");
        TableInfoHelper.initTableInfo(assistant, SystemCheckRecord.class);
    }

    @Test
    void healthyCheckShouldNotAlert() {
        SystemCheckRecordVO vo = service.record(check(true, 10, true, 5, 100, 1000));

        assertFalse(vo.alert());
        assertNull(vo.alertReason());
        assertEquals("up", vo.status());
        verify(recordMapper).insert(any(SystemCheckRecord.class));
        verify(notificationService, never()).notify(any(), any(), any(), any(), any(), any());
    }

    @Test
    void databaseDownShouldNotifyAllAdmins() {
        doReturn(List.of("u1", "u2")).when(userService).adminUserIds();

        SystemCheckRecordVO vo = service.record(check(false, 0, true, 5, 100, 1000));

        assertTrue(vo.alert());
        assertEquals("数据库不可用", vo.alertReason());
        verify(notificationService, times(2)).notify(any(), eq("system"), eq("error"),
                eq("系统自检告警"), anyString(), eq("/admin/system"));
        verify(alertSettingService).notifyExternal("数据库不可用", "error");
    }

    @Test
    void quietHoursShouldSuppressNotifications() {
        doReturn(true).when(alertSettingService).isQuietNow();
        doReturn(List.of("u1")).when(userService).adminUserIds();

        SystemCheckRecordVO vo = service.record(check(false, 0, true, 5, 100, 1000));

        assertTrue(vo.alert());
        verify(notificationService, never()).notify(any(), any(), any(), any(), any(), any());
        verify(alertSettingService, never()).notifyExternal(anyString(), anyString());
    }

    @Test
    void highLatencyAndHeapShouldBeReported() {
        SystemCheckRecordVO vo = service.record(check(true, 1500, true, 1200, 900, 1000));

        assertTrue(vo.alert());
        assertEquals("数据库探测延迟 1500ms；Redis 探测延迟 1200ms；堆内存占用 90%", vo.alertReason());
    }

    @Test
    void repeatedSameAlertShouldNotNotifyAgain() {
        SystemCheckRecord previous = new SystemCheckRecord();
        previous.setAlertFlag(1);
        previous.setAlertReason("数据库不可用");
        doReturn(previous).when(recordMapper).selectOne(any());

        SystemCheckRecordVO vo = service.record(check(false, 0, true, 5, 100, 1000));

        assertTrue(vo.alert());
        verify(notificationService, never()).notify(any(), any(), any(), any(), any(), any());
    }

    @Test
    void changedAlertReasonShouldNotify() {
        SystemCheckRecord previous = new SystemCheckRecord();
        previous.setAlertFlag(1);
        previous.setAlertReason("数据库不可用");
        doReturn(previous).when(recordMapper).selectOne(any());
        doReturn(List.of("u1")).when(userService).adminUserIds();

        service.record(check(false, 0, false, 0, 100, 1000));

        verify(notificationService).notify(eq("u1"), eq("system"), eq("error"),
                eq("系统自检告警"), anyString(), eq("/admin/system"));
    }

    @Test
    void historyShouldClampLimit() {
        doReturn(List.of()).when(recordMapper).selectList(any());

        assertEquals(List.of(), service.history(0));
        assertEquals(List.of(), service.history(500));
    }

    @Test
    void purgeShouldReturnDeletedRows() {
        doReturn(3).when(recordMapper).delete(any());

        assertEquals(3, service.purgeOlderThanDays(30));
    }

    private SystemSelfCheckVO check(boolean dbOk, long dbLatency, boolean redisOk, long redisLatency,
                                    long heapUsed, long heapMax) {
        return new SystemSelfCheckVO(
                dbOk && redisOk ? "up" : "degraded",
                "1.0.0",
                System.currentTimeMillis(),
                3600,
                new SystemSelfCheckVO.ComponentCheck("database", dbOk, dbLatency, null),
                new SystemSelfCheckVO.ComponentCheck("redis", redisOk, redisLatency, null),
                new SystemSelfCheckVO.ComponentCheck("python", true, 0, "未启用（Mock 模式）"),
                new SystemSelfCheckVO.JvmMetrics(heapUsed, heapMax, 4, 20, "21"));
    }
}
