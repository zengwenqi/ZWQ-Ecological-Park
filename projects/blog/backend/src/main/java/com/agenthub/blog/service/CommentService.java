package com.agenthub.blog.service;

import com.agenthub.blog.common.id.Ulid;
import com.agenthub.blog.common.rate.RateLimiter;
import com.agenthub.blog.dto.CommentCreateRequest;
import com.agenthub.blog.dto.CommentPage;
import com.agenthub.blog.dto.CommentView;
import com.agenthub.blog.entity.MomentComment;
import com.agenthub.blog.mapper.MomentCommentMapper;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 评论：根评论分页，回复随根评论返回一层；匿名访客以 X-Visitor-Id 归属。
 */
@Service
public class CommentService {

    private static final Set<String> TARGET_TYPES = Set.of("article", "moment");
    private static final int DEFAULT_SIZE = 10;
    private static final int MAX_SIZE = 50;
    private static final String DEFAULT_NICKNAME = "匿名访客";
    private static final Duration ROOT_WINDOW = Duration.ofSeconds(10);
    private static final Duration REPLY_WINDOW = Duration.ofSeconds(3);
    private static final Duration IP_WINDOW = Duration.ofMinutes(1);
    private static final int IP_LIMIT = 20;

    private final MomentCommentMapper commentMapper;
    private final SensitiveWordFilter sensitiveWordFilter;
    private final RateLimiter rateLimiter;

    public CommentService(MomentCommentMapper commentMapper,
                          SensitiveWordFilter sensitiveWordFilter,
                          RateLimiter rateLimiter) {
        this.commentMapper = commentMapper;
        this.sensitiveWordFilter = sensitiveWordFilter;
        this.rateLimiter = rateLimiter;
    }

    public CommentPage list(String targetType, String targetId, int page, int size, String visitorId) {
        validateTarget(targetType, targetId);
        int safePage = Math.max(1, page);
        int safeSize = size <= 0 ? DEFAULT_SIZE : Math.min(size, MAX_SIZE);

        long total = commentMapper.selectCount(new LambdaQueryWrapper<MomentComment>()
                .eq(MomentComment::getTargetType, targetType)
                .eq(MomentComment::getTargetId, targetId)
                .isNull(MomentComment::getParentId)
                .eq(MomentComment::getStatus, 1));

        List<MomentComment> roots = commentMapper.selectList(new LambdaQueryWrapper<MomentComment>()
                .eq(MomentComment::getTargetType, targetType)
                .eq(MomentComment::getTargetId, targetId)
                .isNull(MomentComment::getParentId)
                .eq(MomentComment::getStatus, 1)
                .orderByDesc(MomentComment::getCreatedAt)
                .last("LIMIT " + safeSize + " OFFSET " + (long) (safePage - 1) * safeSize));

        if (roots.isEmpty()) {
            return new CommentPage(total, safePage, safeSize, List.of());
        }

        List<String> rootIds = roots.stream().map(MomentComment::getId).toList();
        List<MomentComment> replies = commentMapper.selectList(new LambdaQueryWrapper<MomentComment>()
                .in(MomentComment::getRootId, rootIds)
                .eq(MomentComment::getStatus, 1)
                .orderByAsc(MomentComment::getCreatedAt));

        Map<String, String> nicknames = new HashMap<>();
        roots.forEach(row -> nicknames.put(row.getId(), row.getNickname()));
        replies.forEach(row -> nicknames.put(row.getId(), row.getNickname()));

        Map<String, List<CommentView>> grouped = new HashMap<>();
        for (MomentComment reply : replies) {
            CommentView view = toView(reply, visitorId,
                    reply.getParentId() == null ? null : nicknames.get(reply.getParentId()));
            grouped.computeIfAbsent(reply.getRootId(), key -> new ArrayList<>()).add(view);
        }

        List<CommentView> items = roots.stream()
                .map(root -> toView(root, visitorId, null, grouped.getOrDefault(root.getId(), List.of())))
                .toList();
        return new CommentPage(total, safePage, safeSize, items);
    }

    @Transactional
    public CommentView create(CommentCreateRequest request, String visitorId, String ip, String ua) {
        String targetType = validateTarget(request.targetType(), request.targetId());
        if (visitorId == null || visitorId.isBlank() || visitorId.length() > 64) {
            throw new IllegalArgumentException("缺少有效的访客标识");
        }

        String content = request.content() == null ? "" : request.content().trim();
        if (content.isEmpty()) {
            throw new IllegalArgumentException("评论内容不能为空");
        }
        String hitWord = sensitiveWordFilter.hit(content);
        if (hitWord != null) {
            throw new IllegalArgumentException("评论包含不适合发布的内容，请修改后再试");
        }

        boolean isReply = request.parentId() != null && !request.parentId().isBlank();
        String message = "评论太频繁，休息一下再发吧";
        if (isReply) {
            rateLimiter.check("comment-reply", "visitor", visitorId, 1, REPLY_WINDOW, message);
        } else {
            rateLimiter.check("comment", "visitor", visitorId, 1, ROOT_WINDOW, message);
        }
        rateLimiter.check("comment", "ip", ip, IP_LIMIT, IP_WINDOW, message);

        MomentComment parent = null;
        String rootId = null;
        if (isReply) {
            parent = commentMapper.selectById(request.parentId());
            if (parent == null
                    || !Objects.equals(parent.getStatus(), 1)
                    || !Objects.equals(parent.getTargetType(), targetType)
                    || !Objects.equals(parent.getTargetId(), request.targetId())) {
                throw new IllegalArgumentException("要回复的评论不存在");
            }
            rootId = parent.getRootId() != null ? parent.getRootId() : parent.getId();
        }

        MomentComment row = new MomentComment();
        row.setId(Ulid.generate());
        row.setTargetType(targetType);
        row.setTargetId(request.targetId());
        row.setRootId(rootId);
        row.setParentId(parent == null ? null : parent.getId());
        row.setVisitorId(visitorId);
        row.setNickname(normalizeNickname(request.nickname()));
        row.setWebsite(normalizeWebsite(request.website()));
        row.setIp(truncate(ip, 64));
        row.setUa(truncate(ua, 255));
        row.setContent(content);
        row.setLikeCount(0);
        row.setStatus(1);
        row.setDeleted(0);
        row.setCreatedAt(LocalDateTime.now());
        commentMapper.insert(row);

        return toView(row, visitorId, parent == null ? null : parent.getNickname(), List.of());
    }

    @Transactional
    public void delete(String id, String visitorId) {
        MomentComment row = commentMapper.selectById(id);
        if (row == null) {
            throw new IllegalArgumentException("评论不存在");
        }
        if (visitorId == null || !Objects.equals(row.getVisitorId(), visitorId)) {
            throw new IllegalArgumentException("只能删除自己的评论");
        }
        commentMapper.deleteById(id);
        if (row.getRootId() == null) {
            commentMapper.delete(new LambdaQueryWrapper<MomentComment>().eq(MomentComment::getRootId, id));
        }
    }

    private CommentView toView(MomentComment row, String visitorId, String replyTo) {
        return toView(row, visitorId, replyTo, List.of());
    }

    private CommentView toView(MomentComment row, String visitorId, String replyTo, List<CommentView> replies) {
        return new CommentView(
                row.getId(),
                row.getNickname(),
                row.getWebsite(),
                row.getContent(),
                row.getCreatedAt(),
                row.getLikeCount() == null ? 0 : row.getLikeCount(),
                visitorId != null && Objects.equals(row.getVisitorId(), visitorId),
                replyTo,
                replies
        );
    }

    private String normalizeNickname(String nickname) {
        String value = nickname == null ? "" : nickname.trim();
        return value.isEmpty() ? DEFAULT_NICKNAME : value;
    }

    private String normalizeWebsite(String website) {
        String value = website == null ? "" : website.trim();
        if (value.isEmpty()) {
            return null;
        }
        if (!value.startsWith("http://") && !value.startsWith("https://")) {
            throw new IllegalArgumentException("站点地址需要以 http:// 或 https:// 开头");
        }
        return value;
    }

    private String truncate(String value, int max) {
        if (value == null) {
            return null;
        }
        return value.length() <= max ? value : value.substring(0, max);
    }

    private String validateTarget(String targetType, String targetId) {
        if (targetType == null || !TARGET_TYPES.contains(targetType)) {
            throw new IllegalArgumentException("不支持的评论对象类型");
        }
        if (targetId == null || targetId.isBlank() || targetId.length() > 64) {
            throw new IllegalArgumentException("评论对象标识无效");
        }
        return targetType;
    }
}
