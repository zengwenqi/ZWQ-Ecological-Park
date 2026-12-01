package com.agenthub.blog.service;

import com.agenthub.blog.common.id.Ulid;
import com.agenthub.blog.dto.CheckinState;
import com.agenthub.blog.entity.SiteCheckin;
import com.agenthub.blog.mapper.SiteCheckinMapper;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import java.time.LocalDate;
import java.time.LocalDateTime;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 打卡：同一访客每天一条（唯一索引兜底），连续天数按「昨日是否有记录」递推。
 */
@Service
public class CheckinService {

    private static final String DEFAULT_NICKNAME = "匿名访客";

    private final SiteCheckinMapper checkinMapper;

    public CheckinService(SiteCheckinMapper checkinMapper) {
        this.checkinMapper = checkinMapper;
    }

    public CheckinState stats(String visitorId) {
        LocalDate today = LocalDate.now();
        long todayCount = checkinMapper.selectCount(new LambdaQueryWrapper<SiteCheckin>()
                .eq(SiteCheckin::getCheckinDate, today));
        long totalCount = checkinMapper.selectCount(null);

        SiteCheckin mine = find(visitorId, today);
        int streak;
        if (mine != null) {
            streak = nz(mine.getStreak());
        } else {
            SiteCheckin yesterday = find(visitorId, today.minusDays(1));
            streak = yesterday == null ? 0 : nz(yesterday.getStreak());
        }
        return new CheckinState(mine != null, todayCount, totalCount, streak);
    }

    @Transactional
    public CheckinState checkin(String visitorId, String nickname) {
        if (visitorId == null || visitorId.isBlank() || visitorId.length() > 64) {
            throw new IllegalArgumentException("缺少有效的访客标识");
        }
        LocalDate today = LocalDate.now();
        if (find(visitorId, today) != null) {
            return stats(visitorId);
        }
        SiteCheckin yesterday = find(visitorId, today.minusDays(1));
        int streak = yesterday == null ? 1 : nz(yesterday.getStreak()) + 1;

        SiteCheckin row = new SiteCheckin();
        row.setId(Ulid.generate());
        row.setVisitorId(visitorId);
        row.setNickname(normalizeNickname(nickname));
        row.setCheckinDate(today);
        row.setStreak(streak);
        row.setCreatedAt(LocalDateTime.now());
        try {
            checkinMapper.insert(row);
        } catch (DuplicateKeyException ignored) {
            // 并发重复提交，唯一索引兜底，按已打卡处理
        }
        return stats(visitorId);
    }

    private SiteCheckin find(String visitorId, LocalDate date) {
        if (visitorId == null || visitorId.isBlank()) {
            return null;
        }
        return checkinMapper.selectOne(new LambdaQueryWrapper<SiteCheckin>()
                .eq(SiteCheckin::getVisitorId, visitorId)
                .eq(SiteCheckin::getCheckinDate, date)
                .last("LIMIT 1"));
    }

    private int nz(Integer value) {
        return value == null ? 0 : value;
    }

    private String normalizeNickname(String nickname) {
        String value = nickname == null ? "" : nickname.trim();
        return value.isEmpty() ? DEFAULT_NICKNAME : value;
    }
}
