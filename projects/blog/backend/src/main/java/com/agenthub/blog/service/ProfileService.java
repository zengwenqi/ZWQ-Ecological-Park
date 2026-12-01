package com.agenthub.blog.service;

import com.agenthub.blog.dto.AuthorArticleView;
import com.agenthub.blog.dto.ProfileStats;
import com.agenthub.blog.dto.ProfileView;
import com.agenthub.blog.dto.PublicProfileView;
import com.agenthub.blog.entity.Article;
import com.agenthub.blog.entity.BlogUser;
import com.agenthub.blog.entity.FoodCheckin;
import com.agenthub.blog.entity.FoodSpot;
import com.agenthub.blog.entity.Moment;
import com.agenthub.blog.entity.MusicTrack;
import com.agenthub.blog.entity.UserFollow;
import com.agenthub.blog.mapper.ArticleMapper;
import com.agenthub.blog.mapper.FoodCheckinMapper;
import com.agenthub.blog.mapper.FoodSpotMapper;
import com.agenthub.blog.mapper.MomentMapper;
import com.agenthub.blog.mapper.MusicTrackMapper;
import com.agenthub.blog.mapper.UserFollowMapper;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import java.util.List;
import org.springframework.stereotype.Service;

/**
 * 人员档案：把散在各业务表里的「这个人的东西」收成一份可读的画像。
 *
 * <p>计数口径与各列表页保持一致：文章只认已发布，动态与食记只认未删除的公开记录，
 * 音乐只认审核通过的曲目。</p>
 */
@Service
public class ProfileService {

    private static final String PUBLIC = "public";

    private final UserService users;
    private final ArticleMapper articleMapper;
    private final MomentMapper momentMapper;
    private final FoodCheckinMapper checkinMapper;
    private final FoodSpotMapper spotMapper;
    private final MusicTrackMapper trackMapper;
    private final UserFollowMapper followMapper;

    public ProfileService(UserService users,
                          ArticleMapper articleMapper,
                          MomentMapper momentMapper,
                          FoodCheckinMapper checkinMapper,
                          FoodSpotMapper spotMapper,
                          MusicTrackMapper trackMapper,
                          UserFollowMapper followMapper) {
        this.users = users;
        this.articleMapper = articleMapper;
        this.momentMapper = momentMapper;
        this.checkinMapper = checkinMapper;
        this.spotMapper = spotMapper;
        this.trackMapper = trackMapper;
        this.followMapper = followMapper;
    }

    /** 本人档案，含邮箱与身份中心绑定状态 */
    public ProfileView me(long userId) {
        BlogUser user = requireUser(userId);
        return ProfileView.from(user, stats(userId));
    }

    /** 公开档案，邮箱与内部标识不外泄 */
    public PublicProfileView profile(long userId, Long viewerId) {
        BlogUser user = requireUser(userId);
        boolean self = viewerId != null && viewerId == userId;
        return PublicProfileView.from(user, stats(userId), self);
    }

    /** 作者主页的文章列表：只给已发布的，按发布时间倒序 */
    public List<AuthorArticleView> articles(long userId, int limit) {
        requireUser(userId);
        int size = Math.max(1, Math.min(limit, 60));
        return articleMapper.selectList(new LambdaQueryWrapper<Article>()
                        .eq(Article::getAuthorUserId, userId)
                        .eq(Article::getStatus, ArticleService.STATUS_PUBLISHED)
                        .eq(Article::getDeleted, 0)
                        .orderByDesc(Article::getPublishedAt)
                        .last("limit " + size))
                .stream()
                .map(row -> new AuthorArticleView(row.getId(), row.getSlug(), row.getTitle(),
                        row.getDescription(), row.getCover(), row.getPublishedAt()))
                .toList();
    }

    private ProfileStats stats(long userId) {
        long articles = articleMapper.selectCount(new LambdaQueryWrapper<Article>()
                .eq(Article::getAuthorUserId, userId)
                .eq(Article::getStatus, ArticleService.STATUS_PUBLISHED)
                .eq(Article::getDeleted, 0));
        long moments = momentMapper.selectCount(new LambdaQueryWrapper<Moment>()
                .eq(Moment::getUserId, userId)
                .eq(Moment::getStatus, 1)
                .eq(Moment::getDeleted, 0));
        long checkins = checkinMapper.selectCount(new LambdaQueryWrapper<FoodCheckin>()
                .eq(FoodCheckin::getUserId, userId)
                .eq(FoodCheckin::getVisibility, PUBLIC)
                .eq(FoodCheckin::getDeleted, 0));
        long spots = spotMapper.selectCount(new LambdaQueryWrapper<FoodSpot>()
                .eq(FoodSpot::getUserId, userId)
                .eq(FoodSpot::getDeleted, 0));
        long tracks = trackMapper.selectCount(new LambdaQueryWrapper<MusicTrack>()
                .eq(MusicTrack::getOwnerUserId, userId)
                .eq(MusicTrack::getStatus, 1)
                .eq(MusicTrack::getDeleted, 0));
        long followers = followMapper.selectCount(new LambdaQueryWrapper<UserFollow>()
                .eq(UserFollow::getFolloweeId, userId));
        return new ProfileStats(articles, moments, checkins, spots, tracks, followers);
    }

    private BlogUser requireUser(long userId) {
        BlogUser user = users.find(userId);
        if (user == null) {
            throw new IllegalArgumentException("账号不存在");
        }
        return user;
    }
}
