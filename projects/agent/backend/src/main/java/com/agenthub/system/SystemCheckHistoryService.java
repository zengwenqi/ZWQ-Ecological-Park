package com.agenthub.system;

import com.agenthub.common.util.Ulid;
import com.agenthub.notification.NotificationService;
import com.agenthub.system.entity.SystemCheckRecord;
import com.agenthub.system.mapper.SystemCheckRecordMapper;
import com.agenthub.system.vo.SystemCheckRecordVO;
import com.agenthub.system.vo.SystemSelfCheckVO;
import com.agenthub.user.service.UserService;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;

/**
 * 系统自检历史与阈值告警，契约见 05 §12.22。
 *
 * <p>每次探测落一条历史；命中阈值时给全部管理员发站内通知，
 * 仅在告警状态首次出现或原因变化时通知，避免每 5 分钟重复打扰。</p>
 */
@Service
public class SystemCheckHistoryService {

    private static final int MAX_HISTORY = 50;
    private static final long HEAP_ALERT_RATIO = 90;
    private static final long LATENCY_ALERT_MS = 1000;

    private final SystemCheckRecordMapper recordMapper;
    private final UserService userService;
    private final NotificationService notificationService;
    private final SystemAlertSettingService alertSettingService;

    public SystemCheckHistoryService(SystemCheckRecordMapper recordMapper,
                                     UserService userService,
                                     NotificationService notificationService,
                                     SystemAlertSettingService alertSettingService) {
        this.recordMapper = recordMapper;
        this.userService = userService;
        this.notificationService = notificationService;
        this.alertSettingService = alertSettingService;
    }

    /** 执行一次探测并落库，返回原始检查结果。 */
    public SystemSelfCheckVO checkAndRecord(SystemSelfCheckService selfCheckService) {
        SystemSelfCheckVO check = selfCheckService.check();
        record(check);
        return check;
    }

    public SystemCheckRecordVO record(SystemSelfCheckVO check) {
        String reason = evaluateAlert(check);
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);

        SystemCheckRecord record = new SystemCheckRecord();
        record.setId(Ulid.generate());
        record.setStatus(check.status());
        record.setDbOk(check.database().ok() ? 1 : 0);
        record.setDbLatencyMs(check.database().latencyMs());
        record.setRedisOk(check.redis().ok() ? 1 : 0);
        record.setRedisLatencyMs(check.redis().latencyMs());
        record.setHeapUsedMb(check.jvm().heapUsedMb());
        record.setHeapMaxMb(check.jvm().heapMaxMb());
        record.setThreadCount(check.jvm().threadCount());
        record.setAlertFlag(reason == null ? 0 : 1);
        record.setAlertReason(reason);
        record.setCheckedAt(now);

        SystemCheckRecord previous = recordMapper.selectOne(Wrappers.<SystemCheckRecord>lambdaQuery()
                .orderByDesc(SystemCheckRecord::getCheckedAt)
                .orderByDesc(SystemCheckRecord::getId)
                .last("LIMIT 1"));
        recordMapper.insert(record);

        if (reason != null && shouldNotify(previous, reason) && !alertSettingService.isQuietNow()) {
            notifyAdmins(reason);
            alertSettingService.notifyExternal(reason, "error");
        }
        return toVo(record);
    }

    /** 最近 {@code limit} 条历史，按检测时间倒序。 */
    public List<SystemCheckRecordVO> history(int limit) {
        int size = Math.min(Math.max(1, limit), MAX_HISTORY);
        return recordMapper.selectList(Wrappers.<SystemCheckRecord>lambdaQuery()
                        .orderByDesc(SystemCheckRecord::getCheckedAt)
                        .orderByDesc(SystemCheckRecord::getId)
                        .last("LIMIT " + size))
                .stream()
                .map(this::toVo)
                .toList();
    }

    /** 保留 30 天历史，避免表无限增长。 */
    public int purgeOlderThanDays(int days) {
        LocalDateTime threshold = LocalDateTime.now(ZoneOffset.UTC).minusDays(days);
        return recordMapper.delete(Wrappers.<SystemCheckRecord>lambdaQuery()
                .lt(SystemCheckRecord::getCheckedAt, threshold));
    }

    /** 阈值判定：组件异常、探测延迟过高或堆内存占用超过 90%。 */
    private String evaluateAlert(SystemSelfCheckVO check) {
        List<String> reasons = new ArrayList<>();
        if (!check.database().ok()) {
            reasons.add("数据库不可用");
        }
        if (!check.redis().ok()) {
            reasons.add("Redis 不可用");
        }
        if (check.database().ok() && check.database().latencyMs() >= LATENCY_ALERT_MS) {
            reasons.add("数据库探测延迟 " + check.database().latencyMs() + "ms");
        }
        if (check.redis().ok() && check.redis().latencyMs() >= LATENCY_ALERT_MS) {
            reasons.add("Redis 探测延迟 " + check.redis().latencyMs() + "ms");
        }
        if (check.jvm().heapMaxMb() > 0) {
            long ratio = check.jvm().heapUsedMb() * 100 / check.jvm().heapMaxMb();
            if (ratio >= HEAP_ALERT_RATIO) {
                reasons.add("堆内存占用 " + ratio + "%");
            }
        }
        return reasons.isEmpty() ? null : String.join("；", reasons);
    }

    private boolean shouldNotify(SystemCheckRecord previous, String reason) {
        return previous == null
                || !Integer.valueOf(1).equals(previous.getAlertFlag())
                || !reason.equals(previous.getAlertReason());
    }

    private void notifyAdmins(String reason) {
        for (String userId : userService.adminUserIds()) {
            notificationService.notify(userId, "system", "error",
                    "系统自检告警", reason + "，请前往系统自检页查看详情。", "/admin/system");
        }
    }

    private SystemCheckRecordVO toVo(SystemCheckRecord record) {
        return new SystemCheckRecordVO(
                record.getId(),
                record.getStatus(),
                Integer.valueOf(1).equals(record.getDbOk()),
                record.getDbLatencyMs() == null ? 0 : record.getDbLatencyMs(),
                Integer.valueOf(1).equals(record.getRedisOk()),
                record.getRedisLatencyMs() == null ? 0 : record.getRedisLatencyMs(),
                record.getHeapUsedMb() == null ? 0 : record.getHeapUsedMb(),
                record.getHeapMaxMb() == null ? 0 : record.getHeapMaxMb(),
                record.getThreadCount() == null ? 0 : record.getThreadCount(),
                Integer.valueOf(1).equals(record.getAlertFlag()),
                record.getAlertReason(),
                record.getCheckedAt().toInstant(ZoneOffset.UTC).toEpochMilli());
    }
}
