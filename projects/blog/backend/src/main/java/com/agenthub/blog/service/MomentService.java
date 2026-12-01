package com.agenthub.blog.service;

import com.agenthub.blog.common.id.Ulid;
import com.agenthub.blog.common.rate.RateLimiter;
import com.agenthub.blog.dto.MomentCreateRequest;
import com.agenthub.blog.dto.MomentPage;
import com.agenthub.blog.dto.MomentView;
import com.agenthub.blog.entity.Moment;
import com.agenthub.blog.entity.MomentComment;
import com.agenthub.blog.entity.MomentLike;
import com.agenthub.blog.mapper.MomentCommentMapper;
import com.agenthub.blog.mapper.MomentLikeMapper;
import com.agenthub.blog.mapper.MomentMapper;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 动态：短文 + 图片，匿名访客以 X-Visitor-Id 归属；计数实时按行数统计，与点赞保持一致。
 */
@Service
public class MomentService {

    private static final String TARGET_TYPE = "moment";
    private static final int DEFAULT_SIZE = 10;
    private static final int MAX_SIZE = 50;
    private static final int MAX_IMAGES = 9;
    private static final int MAX_IMAGE_URL = 500;
    private static final Duration VISITOR_WINDOW = Duration.ofSeconds(30);
    private static final Duration IP_WINDOW = Duration.ofMinutes(1);
    private static final int IP_LIMIT = 5;

    private final MomentMapper momentMapper;
    private final MomentLikeMapper likeMapper;
    private final MomentCommentMapper commentMapper;
    private final SensitiveWordFilter sensitiveWordFilter;
    private final ObjectMapper objectMapper;
    private final RateLimiter rateLimiter;

    public MomentService(MomentMapper momentMapper,
                         MomentLikeMapper likeMapper,
                         MomentCommentMapper commentMapper,
                         SensitiveWordFilter sensitiveWordFilter,
                         ObjectMapper objectMapper,
                         RateLimiter rateLimiter) {
        this.momentMapper = momentMapper;
        this.likeMapper = likeMapper;
        this.commentMapper = commentMapper;
        this.sensitiveWordFilter = sensitiveWordFilter;
        this.objectMapper = objectMapper;
        this.rateLimiter = rateLimiter;
    }

    public MomentPage list(int page, int size, String visitorId) {
        int safePage = Math.max(1, page);
        int safeSize = size <= 0 ? DEFAULT_SIZE : Math.min(size, MAX_SIZE);

        long total = momentMapper.selectCount(new LambdaQueryWrapper<Moment>().eq(Moment::getStatus, 1));
        List<Moment> rows = momentMapper.selectList(new LambdaQueryWrapper<Moment>()
                .eq(Moment::getStatus, 1)
                .orderByDesc(Moment::getCreatedAt)
                .orderByDesc(Moment::getId)
                .last("LIMIT " + safeSize + " OFFSET " + (long) (safePage - 1) * safeSize));
        if (rows.isEmpty()) {
            return new MomentPage(total, safePage, safeSize, List.of());
        }

        List<String> ids = rows.stream().map(Moment::getId).toList();
        Map<String, Long> likes = likeCounts(ids);
        Map<String, Long> comments = commentCounts(ids);
        List<MomentView> items = rows.stream()
                .map(row -> toView(row, visitorId,
                        likes.getOrDefault(row.getId(), 0L),
                        comments.getOrDefault(row.getId(), 0L)))
                .toList();
        return new MomentPage(total, safePage, safeSize, items);
    }

    public MomentView detail(String id, String visitorId) {
        Moment row = requireVisible(id);
        List<String> ids = List.of(row.getId());
        return toView(row, visitorId,
                likeCounts(ids).getOrDefault(row.getId(), 0L),
                commentCounts(ids).getOrDefault(row.getId(), 0L));
    }

    @Transactional
    public MomentView create(MomentCreateRequest request, String visitorId, String ip) {
        String visitor = requireVisitor(visitorId);
        String content = request.content() == null ? "" : request.content().trim();
        if (content.isEmpty()) {
            throw new IllegalArgumentException("动态内容不能为空");
        }
        if (sensitiveWordFilter.hit(content) != null) {
            throw new IllegalArgumentException("动态包含不适合发布的内容，请修改后再试");
        }
        String message = "刚发过一条动态，歇一会儿再发";
        rateLimiter.check("moment", "visitor", visitor, 1, VISITOR_WINDOW, message);
        rateLimiter.check("moment", "ip", ip, IP_LIMIT, IP_WINDOW, message);

        List<String> images = normalizeImages(request.images());
        String mood = request.mood() == null ? "" : request.mood().trim();

        Moment row = new Moment();
        row.setId(Ulid.generate());
        row.setVisitorId(visitor);
        row.setContent(content);
        row.setImages(images.isEmpty() ? null : writeImages(images));
        row.setMood(mood.isEmpty() ? null : mood);
        row.setLikeCount(0);
        row.setCommentCount(0);
        row.setStatus(1);
        row.setDeleted(0);
        row.setCreatedAt(LocalDateTime.now());
        momentMapper.insert(row);
        return toView(row, visitor, 0L, 0L);
    }

    @Transactional
    public void delete(String id, String visitorId) {
        String visitor = requireVisitor(visitorId);
        Moment row = requireVisible(id);
        if (!Objects.equals(row.getVisitorId(), visitor)) {
            throw new IllegalArgumentException("只能删除自己的动态");
        }
        momentMapper.deleteById(id);
    }

    private Moment requireVisible(String id) {
        Moment row = id == null || id.isBlank() ? null : momentMapper.selectById(id);
        if (row == null || !Objects.equals(row.getStatus(), 1)) {
            throw new IllegalArgumentException("动态不存在");
        }
        return row;
    }

    private MomentView toView(Moment row, String visitorId, long likeCount, long commentCount) {
        boolean mine = visitorId != null && Objects.equals(row.getVisitorId(), visitorId);
        return new MomentView(
                row.getId(),
                row.getContent(),
                readImages(row.getImages()),
                row.getMood(),
                likeCount,
                commentCount,
                row.getCreatedAt(),
                mine
        );
    }

    private Map<String, Long> likeCounts(List<String> ids) {
        return groupCount(likeMapper.selectMaps(new QueryWrapper<MomentLike>()
                .select("target_id AS tid", "COUNT(*) AS cnt")
                .eq("target_type", TARGET_TYPE)
                .in("target_id", ids)
                .groupBy("target_id")));
    }

    private Map<String, Long> commentCounts(List<String> ids) {
        return groupCount(commentMapper.selectMaps(new QueryWrapper<MomentComment>()
                .select("target_id AS tid", "COUNT(*) AS cnt")
                .eq("target_type", TARGET_TYPE)
                .eq("status", 1)
                .in("target_id", ids)
                .groupBy("target_id")));
    }

    private Map<String, Long> groupCount(List<Map<String, Object>> rows) {
        Map<String, Long> result = new HashMap<>();
        for (Map<String, Object> row : rows) {
            Object id = row.get("tid");
            Object count = row.get("cnt");
            if (id != null && count instanceof Number number) {
                result.put(String.valueOf(id), number.longValue());
            }
        }
        return result;
    }

    private List<String> normalizeImages(List<String> images) {
        if (images == null || images.isEmpty()) {
            return List.of();
        }
        if (images.size() > MAX_IMAGES) {
            throw new IllegalArgumentException("最多 9 张图片");
        }
        LinkedHashSet<String> unique = new LinkedHashSet<>();
        for (String raw : images) {
            String value = raw == null ? "" : raw.trim();
            if (value.isEmpty()) {
                continue;
            }
            if (value.length() > MAX_IMAGE_URL) {
                throw new IllegalArgumentException("图片地址过长");
            }
            if (!value.startsWith("http://") && !value.startsWith("https://")) {
                throw new IllegalArgumentException("图片地址需要以 http:// 或 https:// 开头");
            }
            unique.add(value);
        }
        return List.copyOf(unique);
    }

    private String writeImages(List<String> images) {
        try {
            return objectMapper.writeValueAsString(images);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("图片列表序列化失败", ex);
        }
    }

    private List<String> readImages(String json) {
        if (json == null || json.isBlank()) {
            return List.of();
        }
        try {
            return objectMapper.readValue(json, new TypeReference<List<String>>() {
            });
        } catch (JsonProcessingException ex) {
            return List.of();
        }
    }

    private String requireVisitor(String visitorId) {
        if (visitorId == null || visitorId.isBlank() || visitorId.length() > 64) {
            throw new IllegalArgumentException("缺少有效的访客标识");
        }
        return visitorId;
    }
}
