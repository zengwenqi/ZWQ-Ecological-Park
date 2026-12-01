package com.agenthub.blog.service;

import com.agenthub.blog.common.id.Ulid;
import com.agenthub.blog.common.rate.RateLimiter;
import com.agenthub.blog.dto.BarrageCreateRequest;
import com.agenthub.blog.dto.BarrageView;
import com.agenthub.blog.entity.SiteBarrage;
import com.agenthub.blog.mapper.SiteBarrageMapper;
import com.agenthub.blog.ws.BarrageBroadcaster;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;
import org.springframework.stereotype.Service;

/**
 * 弹幕：全站轻互动，直接展示（status=1），同一访客 20 秒内只能发一条。
 */
@Service
public class BarrageService {

    private static final int DEFAULT_LIMIT = 30;
    private static final int MAX_LIMIT = 50;
    private static final Duration VISITOR_WINDOW = Duration.ofSeconds(20);
    private static final Duration IP_WINDOW = Duration.ofMinutes(1);
    private static final int IP_LIMIT = 10;
    private static final String DEFAULT_NICKNAME = "匿名访客";
    private static final String[] COLORS = {"#FF7BA9", "#B79CFF", "#5EC8BD", "#FF9E7A", "#7FB6FF"};

    private final SiteBarrageMapper barrageMapper;
    private final SensitiveWordFilter sensitiveWordFilter;
    private final RateLimiter rateLimiter;
    private final BarrageBroadcaster broadcaster;

    public BarrageService(SiteBarrageMapper barrageMapper,
                          SensitiveWordFilter sensitiveWordFilter,
                          RateLimiter rateLimiter,
                          BarrageBroadcaster broadcaster) {
        this.barrageMapper = barrageMapper;
        this.sensitiveWordFilter = sensitiveWordFilter;
        this.rateLimiter = rateLimiter;
        this.broadcaster = broadcaster;
    }

    public List<BarrageView> recent(int limit) {
        int safeLimit = limit <= 0 ? DEFAULT_LIMIT : Math.min(limit, MAX_LIMIT);
        return barrageMapper.selectList(new LambdaQueryWrapper<SiteBarrage>()
                        .eq(SiteBarrage::getStatus, 1)
                        .orderByDesc(SiteBarrage::getCreatedAt)
                        .last("LIMIT " + safeLimit))
                .stream()
                .map(this::toView)
                .toList();
    }

    public BarrageView send(BarrageCreateRequest request, String visitorId, String ip) {
        String visitor = requireVisitor(visitorId);
        String content = request.content() == null ? "" : request.content().trim();
        if (content.isEmpty()) {
            throw new IllegalArgumentException("弹幕内容不能为空");
        }
        if (sensitiveWordFilter.hit(content) != null) {
            throw new IllegalArgumentException("弹幕包含不适合发布的内容，请修改后再试");
        }
        String message = "弹幕发太快啦，歇一会儿再发";
        rateLimiter.check("barrage", "visitor", visitor, 1, VISITOR_WINDOW, message);
        rateLimiter.check("barrage", "ip", ip, IP_LIMIT, IP_WINDOW, message);

        SiteBarrage row = new SiteBarrage();
        row.setId(Ulid.generate());
        row.setVisitorId(visitor);
        row.setNickname(normalizeNickname(request.nickname()));
        row.setContent(content);
        row.setColor(COLORS[Math.floorMod(content.hashCode(), COLORS.length)]);
        row.setStatus(1);
        row.setDeleted(0);
        row.setCreatedAt(LocalDateTime.now());
        barrageMapper.insert(row);
        BarrageView view = toView(row);
        broadcaster.broadcast(view);
        return view;
    }

    private BarrageView toView(SiteBarrage row) {
        return new BarrageView(row.getId(), row.getNickname(), row.getContent(), row.getColor(), row.getCreatedAt());
    }

    private String requireVisitor(String visitorId) {
        if (visitorId == null || visitorId.isBlank() || visitorId.length() > 64) {
            throw new IllegalArgumentException("缺少有效的访客标识");
        }
        return visitorId;
    }

    private String normalizeNickname(String nickname) {
        String value = nickname == null ? "" : nickname.trim();
        return value.isEmpty() ? DEFAULT_NICKNAME : value;
    }
}
