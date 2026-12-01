package com.agenthub.blog.service;

import com.agenthub.blog.common.id.Ulid;
import com.agenthub.blog.common.rate.RateLimiter;
import com.agenthub.blog.dto.LikeRequest;
import com.agenthub.blog.dto.LikeState;
import com.agenthub.blog.entity.Article;
import com.agenthub.blog.entity.MomentLike;
import com.agenthub.blog.mapper.ArticleMapper;
import com.agenthub.blog.mapper.MomentLikeMapper;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import java.time.Duration;
import java.util.Set;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;

/**
 * 点赞：唯一索引保证幂等，计数实时按行数统计（Redis 加速留待后续）。
 * 文章点赞同时维护 article.like_count 冗余列，供榜单与管理端直接读取。
 */
@Service
public class LikeService {

    private static final Set<String> TARGET_TYPES = Set.of("article", "moment", "comment");
    private static final Duration WINDOW = Duration.ofMinutes(1);
    private static final int VISITOR_LIMIT = 60;
    private static final int IP_LIMIT = 120;

    private final MomentLikeMapper likeMapper;
    private final ArticleMapper articleMapper;
    private final RateLimiter rateLimiter;

    public LikeService(MomentLikeMapper likeMapper, ArticleMapper articleMapper, RateLimiter rateLimiter) {
        this.likeMapper = likeMapper;
        this.articleMapper = articleMapper;
        this.rateLimiter = rateLimiter;
    }

    public LikeState like(LikeRequest request, String visitorId, String ip) {
        String type = validateTarget(request.targetType(), request.targetId());
        if (visitorId == null || visitorId.isBlank() || visitorId.length() > 64) {
            throw new IllegalArgumentException("缺少有效的访客标识");
        }
        if (likeMapper.selectCount(byTarget(type, request.targetId()).eq(MomentLike::getVisitorId, visitorId)) > 0) {
            return stats(type, request.targetId(), visitorId);
        }
        String message = "点赞太频繁，歇一会儿再点";
        rateLimiter.check("like", "visitor", visitorId, VISITOR_LIMIT, WINDOW, message);
        rateLimiter.check("like", "ip", ip, IP_LIMIT, WINDOW, message);
        MomentLike row = new MomentLike();
        row.setId(Ulid.generate());
        row.setTargetType(type);
        row.setTargetId(request.targetId());
        row.setVisitorId(visitorId);
        try {
            likeMapper.insert(row);
            if ("article".equals(type)) {
                bumpArticle(request.targetId(), 1);
            }
        } catch (DuplicateKeyException ignored) {
            // 并发重复提交，唯一索引兜底，按已点赞处理
        }
        return stats(type, request.targetId(), visitorId);
    }

    public LikeState unlike(String targetType, String targetId, String visitorId) {
        String type = validateTarget(targetType, targetId);
        if (visitorId == null || visitorId.isBlank()) {
            throw new IllegalArgumentException("缺少有效的访客标识");
        }
        int removed = likeMapper.delete(byTarget(type, targetId).eq(MomentLike::getVisitorId, visitorId));
        if (removed > 0 && "article".equals(type)) {
            bumpArticle(targetId, -1);
        }
        return stats(type, targetId, visitorId);
    }

    /** 文章冗余计数 ±delta；0 下限保护 */
    private void bumpArticle(String articleId, int delta) {
        try {
            articleMapper.update(null, new LambdaUpdateWrapper<Article>()
                    .eq(Article::getId, articleId)
                    .setSql("like_count = GREATEST(like_count + (" + delta + "), 0)"));
        } catch (RuntimeException ignored) {
            // 冗余列同步失败不影响点赞明细
        }
    }

    public LikeState stats(String targetType, String targetId, String visitorId) {
        String type = validateTarget(targetType, targetId);
        long count = likeMapper.selectCount(byTarget(type, targetId));
        boolean liked = visitorId != null
                && !visitorId.isBlank()
                && likeMapper.selectCount(byTarget(type, targetId).eq(MomentLike::getVisitorId, visitorId)) > 0;
        return new LikeState(count, liked);
    }

    private LambdaQueryWrapper<MomentLike> byTarget(String targetType, String targetId) {
        return new LambdaQueryWrapper<MomentLike>()
                .eq(MomentLike::getTargetType, targetType)
                .eq(MomentLike::getTargetId, targetId);
    }

    private String validateTarget(String targetType, String targetId) {
        if (targetType == null || !TARGET_TYPES.contains(targetType)) {
            throw new IllegalArgumentException("不支持的点赞对象类型");
        }
        if (targetId == null || targetId.isBlank() || targetId.length() > 64) {
            throw new IllegalArgumentException("点赞对象标识无效");
        }
        return targetType;
    }
}
