package com.agenthub.blog.service;

import com.agenthub.blog.dto.AdminBarrageRow;
import com.agenthub.blog.dto.AdminChartsView;
import com.agenthub.blog.dto.AdminCheckinRow;
import com.agenthub.blog.dto.AdminCommentRow;
import com.agenthub.blog.dto.AdminFoodRow;
import com.agenthub.blog.dto.AdminMomentRow;
import com.agenthub.blog.dto.AdminPage;
import com.agenthub.blog.dto.AdminStatsView;
import com.agenthub.blog.dto.MetricsRequest;
import com.agenthub.blog.entity.Article;
import com.agenthub.blog.entity.BlogUser;
import com.agenthub.blog.entity.FoodCheckin;
import com.agenthub.blog.entity.FoodSpot;
import com.agenthub.blog.entity.Moment;
import com.agenthub.blog.entity.MomentComment;
import com.agenthub.blog.entity.MomentLike;
import com.agenthub.blog.entity.MusicTrack;
import com.agenthub.blog.entity.Playlist;
import com.agenthub.blog.entity.SiteBarrage;
import com.agenthub.blog.entity.SiteCheckin;
import com.agenthub.blog.mapper.ArticleMapper;
import com.agenthub.blog.mapper.BlogUserMapper;
import com.agenthub.blog.mapper.FoodCheckinMapper;
import com.agenthub.blog.mapper.FoodSpotMapper;
import com.agenthub.blog.mapper.MomentCommentMapper;
import com.agenthub.blog.mapper.MomentLikeMapper;
import com.agenthub.blog.mapper.MomentMapper;
import com.agenthub.blog.mapper.MusicTrackMapper;
import com.agenthub.blog.mapper.PlaylistMapper;
import com.agenthub.blog.mapper.SiteBarrageMapper;
import com.agenthub.blog.mapper.SiteCheckinMapper;
import com.agenthub.blog.mapper.UserFollowMapper;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 站长审核：动态、评论与弹幕的列表、隐藏/恢复、删除。
 * 隐藏即 status=0，前台查询只取 status=1，因此隐藏后立即可见性生效。
 */
@Service
public class AdminService {

    private static final int DEFAULT_SIZE = 20;
    private static final int MAX_SIZE = 100;
    private static final String TARGET_TYPE_MOMENT = "moment";

    private final MomentCommentMapper commentMapper;
    private final SiteBarrageMapper barrageMapper;
    private final MomentMapper momentMapper;
    private final MomentLikeMapper likeMapper;
    private final SiteCheckinMapper checkinMapper;
    private final UserFollowMapper followMapper;
    private final MusicTrackMapper musicTrackMapper;
    private final ArticleMapper articleMapper;
    private final PlaylistMapper playlistMapper;
    private final FoodCheckinMapper foodCheckinMapper;
    private final FoodSpotMapper foodSpotMapper;
    private final BlogUserMapper blogUserMapper;
    private final ObjectMapper objectMapper;

    public AdminService(MomentCommentMapper commentMapper,
                        SiteBarrageMapper barrageMapper,
                        MomentMapper momentMapper,
                        MomentLikeMapper likeMapper,
                        SiteCheckinMapper checkinMapper,
                        UserFollowMapper followMapper,
                        MusicTrackMapper musicTrackMapper,
                        ArticleMapper articleMapper,
                        PlaylistMapper playlistMapper,
                        FoodCheckinMapper foodCheckinMapper,
                        FoodSpotMapper foodSpotMapper,
                        BlogUserMapper blogUserMapper,
                        ObjectMapper objectMapper) {
        this.commentMapper = commentMapper;
        this.barrageMapper = barrageMapper;
        this.momentMapper = momentMapper;
        this.likeMapper = likeMapper;
        this.checkinMapper = checkinMapper;
        this.followMapper = followMapper;
        this.musicTrackMapper = musicTrackMapper;
        this.articleMapper = articleMapper;
        this.playlistMapper = playlistMapper;
        this.foodCheckinMapper = foodCheckinMapper;
        this.foodSpotMapper = foodSpotMapper;
        this.blogUserMapper = blogUserMapper;
        this.objectMapper = objectMapper;
    }

    public AdminPage<AdminCommentRow> comments(int page, int size, String keyword, Integer status) {
        int safePage = Math.max(1, page);
        int safeSize = size <= 0 ? DEFAULT_SIZE : Math.min(size, MAX_SIZE);
        String word = keyword == null ? "" : keyword.trim();
        if (status != null) {
            normalizeStatus(status);
        }

        LambdaQueryWrapper<MomentComment> query = new LambdaQueryWrapper<>();
        query.eq(status != null, MomentComment::getStatus, status);
        if (!word.isEmpty()) {
            query.and(wrapper -> wrapper
                    .like(MomentComment::getContent, word)
                    .or()
                    .like(MomentComment::getNickname, word));
        }
        long total = commentMapper.selectCount(query);

        LambdaQueryWrapper<MomentComment> pageQuery = new LambdaQueryWrapper<MomentComment>()
                .eq(status != null, MomentComment::getStatus, status)
                .orderByDesc(MomentComment::getCreatedAt)
                .last("LIMIT " + safeSize + " OFFSET " + (long) (safePage - 1) * safeSize);
        if (!word.isEmpty()) {
            pageQuery.and(wrapper -> wrapper
                    .like(MomentComment::getContent, word)
                    .or()
                    .like(MomentComment::getNickname, word));
        }
        List<AdminCommentRow> items = commentMapper.selectList(pageQuery).stream()
                .map(row -> new AdminCommentRow(
                        row.getId(),
                        row.getTargetType(),
                        row.getTargetId(),
                        row.getParentId(),
                        row.getNickname(),
                        row.getContent(),
                        row.getWebsite(),
                        row.getIp(),
                        row.getStatus() == null ? 1 : row.getStatus(),
                        row.getCreatedAt()))
                .toList();
        return new AdminPage<>(total, safePage, safeSize, items);
    }

    public AdminPage<AdminBarrageRow> barrage(int page, int size, String keyword, Integer status) {
        int safePage = Math.max(1, page);
        int safeSize = size <= 0 ? DEFAULT_SIZE : Math.min(size, MAX_SIZE);
        String word = keyword == null ? "" : keyword.trim();
        if (status != null) {
            normalizeStatus(status);
        }

        LambdaQueryWrapper<SiteBarrage> query = new LambdaQueryWrapper<>();
        query.eq(status != null, SiteBarrage::getStatus, status);
        if (!word.isEmpty()) {
            query.and(wrapper -> wrapper
                    .like(SiteBarrage::getContent, word)
                    .or()
                    .like(SiteBarrage::getNickname, word));
        }
        long total = barrageMapper.selectCount(query);

        LambdaQueryWrapper<SiteBarrage> pageQuery = new LambdaQueryWrapper<SiteBarrage>()
                .eq(status != null, SiteBarrage::getStatus, status)
                .orderByDesc(SiteBarrage::getCreatedAt)
                .last("LIMIT " + safeSize + " OFFSET " + (long) (safePage - 1) * safeSize);
        if (!word.isEmpty()) {
            pageQuery.and(wrapper -> wrapper
                    .like(SiteBarrage::getContent, word)
                    .or()
                    .like(SiteBarrage::getNickname, word));
        }
        List<AdminBarrageRow> items = barrageMapper.selectList(pageQuery).stream()
                .map(row -> new AdminBarrageRow(
                        row.getId(),
                        row.getNickname(),
                        row.getContent(),
                        row.getColor(),
                        row.getStatus() == null ? 1 : row.getStatus(),
                        row.getCreatedAt()))
                .toList();
        return new AdminPage<>(total, safePage, safeSize, items);
    }

    public AdminPage<AdminMomentRow> moments(int page, int size, String keyword, Integer status) {
        int safePage = Math.max(1, page);
        int safeSize = size <= 0 ? DEFAULT_SIZE : Math.min(size, MAX_SIZE);
        String word = keyword == null ? "" : keyword.trim();
        if (status != null) {
            normalizeStatus(status);
        }

        LambdaQueryWrapper<Moment> query = new LambdaQueryWrapper<>();
        query.eq(status != null, Moment::getStatus, status);
        if (!word.isEmpty()) {
            query.like(Moment::getContent, word);
        }
        long total = momentMapper.selectCount(query);

        LambdaQueryWrapper<Moment> pageQuery = new LambdaQueryWrapper<Moment>()
                .eq(status != null, Moment::getStatus, status)
                .orderByDesc(Moment::getCreatedAt)
                .last("LIMIT " + safeSize + " OFFSET " + (long) (safePage - 1) * safeSize);
        if (!word.isEmpty()) {
            pageQuery.like(Moment::getContent, word);
        }
        List<AdminMomentRow> items = momentMapper.selectList(pageQuery).stream()
                .map(row -> new AdminMomentRow(
                        row.getId(),
                        row.getVisitorId(),
                        row.getContent(),
                        readImages(row.getImages()),
                        row.getMood(),
                        row.getStatus() == null ? 1 : row.getStatus(),
                        row.getCreatedAt()))
                .toList();
        return new AdminPage<>(total, safePage, safeSize, items);
    }

    /**
     * 数据概览：全平台总量、文章/曲目待审数与三个隐藏数（status=0）。
     */
    public AdminStatsView stats() {
        return new AdminStatsView(
                momentMapper.selectCount(null),
                commentMapper.selectCount(null),
                barrageMapper.selectCount(null),
                likeMapper.selectCount(null),
                checkinMapper.selectCount(null),
                musicTrackMapper.selectCount(null),
                followMapper.selectCount(null),
                articleMapper.selectCount(null),
                playlistMapper.selectCount(new LambdaQueryWrapper<Playlist>()
                        .ne(Playlist::getKind, PlaylistService.KIND_LIKED)),
                foodCheckinMapper.selectCount(null),
                articleMapper.selectCount(new LambdaQueryWrapper<Article>()
                        .eq(Article::getStatus, ArticleService.STATUS_REVIEW)),
                musicTrackMapper.selectCount(new LambdaQueryWrapper<MusicTrack>()
                        .eq(MusicTrack::getStatus, MusicService.STATUS_PENDING)),
                momentMapper.selectCount(new LambdaQueryWrapper<Moment>().eq(Moment::getStatus, 0)),
                commentMapper.selectCount(new LambdaQueryWrapper<MomentComment>().eq(MomentComment::getStatus, 0)),
                barrageMapper.selectCount(new LambdaQueryWrapper<SiteBarrage>().eq(SiteBarrage::getStatus, 0)));
    }

    /**
     * 概览可视化数据：近 7 日新增趋势 + 三张热门榜单 + 内容构成。
     */
    public AdminChartsView charts() {
        DateTimeFormatter formatter = DateTimeFormatter.ofPattern("yyyy-MM-dd");
        LocalDate today = LocalDate.now();
        List<AdminChartsView.DailyPoint> daily = new ArrayList<>();
        for (int offset = 6; offset >= 0; offset--) {
            LocalDate date = today.minusDays(offset);
            LocalDateTime start = date.atStartOfDay();
            LocalDateTime end = date.plusDays(1).atStartOfDay();
            daily.add(new AdminChartsView.DailyPoint(
                    date.format(formatter),
                    articleMapper.selectCount(new LambdaQueryWrapper<Article>()
                            .ge(Article::getCreatedAt, start).lt(Article::getCreatedAt, end)),
                    musicTrackMapper.selectCount(new LambdaQueryWrapper<MusicTrack>()
                            .ge(MusicTrack::getCreatedAt, start).lt(MusicTrack::getCreatedAt, end)),
                    momentMapper.selectCount(new LambdaQueryWrapper<Moment>()
                            .ge(Moment::getCreatedAt, start).lt(Moment::getCreatedAt, end)),
                    foodCheckinMapper.selectCount(new LambdaQueryWrapper<FoodCheckin>()
                            .ge(FoodCheckin::getCreatedAt, start).lt(FoodCheckin::getCreatedAt, end))));
        }

        List<AdminChartsView.RankArticle> topArticles = articleMapper.selectList(
                        new LambdaQueryWrapper<Article>()
                                .eq(Article::getStatus, ArticleService.STATUS_PUBLISHED)
                                .orderByDesc(Article::getViewCount)
                                .orderByDesc(Article::getLikeCount)
                                .last("LIMIT 5"))
                .stream()
                .map(row -> new AdminChartsView.RankArticle(
                        row.getId(), row.getSlug(), row.getTitle(),
                        row.getViewCount() == null ? 0 : row.getViewCount(),
                        row.getLikeCount() == null ? 0 : row.getLikeCount()))
                .toList();

        List<AdminChartsView.RankMusic> topMusic = musicTrackMapper.selectList(
                        new LambdaQueryWrapper<MusicTrack>()
                                .eq(MusicTrack::getStatus, MusicService.STATUS_PUBLISHED)
                                .orderByDesc(MusicTrack::getPlayCount)
                                .orderByDesc(MusicTrack::getLikeCount)
                                .last("LIMIT 5"))
                .stream()
                .map(row -> new AdminChartsView.RankMusic(
                        row.getId(), row.getTitle(), row.getArtist(),
                        row.getPlayCount() == null ? 0 : row.getPlayCount(),
                        row.getLikeCount() == null ? 0 : row.getLikeCount()))
                .toList();

        List<FoodCheckin> topFoodRows = foodCheckinMapper.selectList(
                new LambdaQueryWrapper<FoodCheckin>()
                        .eq(FoodCheckin::getVisibility, "public")
                        .orderByDesc(FoodCheckin::getLikeCount)
                        .orderByDesc(FoodCheckin::getViewCount)
                        .last("LIMIT 5"));
        Map<String, FoodSpot> topFoodSpots = spotMap(topFoodRows.stream().map(FoodCheckin::getSpotId).toList());
        Map<Long, BlogUser> topFoodAuthors = userMap(topFoodRows.stream().map(FoodCheckin::getUserId).toList());
        List<AdminChartsView.RankFood> topFood = topFoodRows.stream()
                .map(row -> {
                    FoodSpot spot = topFoodSpots.get(row.getSpotId());
                    BlogUser author = topFoodAuthors.get(row.getUserId());
                    return new AdminChartsView.RankFood(
                            row.getId(),
                            spot == null ? "未知店铺" : spot.getName(),
                            author == null ? "食客" : displayName(author),
                            row.getVerdict() == null ? "" : row.getVerdict(),
                            row.getLikeCount() == null ? 0 : row.getLikeCount(),
                            row.getViewCount() == null ? 0 : row.getViewCount());
                })
                .toList();

        AdminChartsView.Composition composition = new AdminChartsView.Composition(
                momentMapper.selectCount(null),
                commentMapper.selectCount(null),
                barrageMapper.selectCount(null),
                articleMapper.selectCount(null),
                musicTrackMapper.selectCount(null),
                playlistMapper.selectCount(new LambdaQueryWrapper<Playlist>()
                        .ne(Playlist::getKind, PlaylistService.KIND_LIKED)),
                foodCheckinMapper.selectCount(null));
        return new AdminChartsView(daily, topArticles, topMusic, topFood, composition);
    }

    /* ---------- 食记管理：打卡列表、数值维护与删除 ---------- */

    public AdminPage<AdminFoodRow> food(int page, int size, String keyword, String visibility) {
        int safePage = Math.max(1, page);
        int safeSize = size <= 0 ? DEFAULT_SIZE : Math.min(size, MAX_SIZE);
        String word = keyword == null ? "" : keyword.trim();
        String scope = visibility == null ? "" : visibility.trim().toLowerCase();

        LambdaQueryWrapper<FoodCheckin> query = new LambdaQueryWrapper<>();
        if ("public".equals(scope) || "private".equals(scope)) {
            query.eq(FoodCheckin::getVisibility, scope);
        }
        long total = foodCheckinMapper.selectCount(query);

        LambdaQueryWrapper<FoodCheckin> pageQuery = new LambdaQueryWrapper<FoodCheckin>()
                .eq("public".equals(scope) || "private".equals(scope), FoodCheckin::getVisibility, scope)
                .orderByDesc(FoodCheckin::getCreatedAt)
                .last("LIMIT " + safeSize + " OFFSET " + (long) (safePage - 1) * safeSize);
        List<FoodCheckin> rows = foodCheckinMapper.selectList(pageQuery);
        Map<String, FoodSpot> spots = spotMap(rows.stream().map(FoodCheckin::getSpotId).toList());
        Map<Long, BlogUser> authors = userMap(rows.stream().map(FoodCheckin::getUserId).toList());

        List<AdminFoodRow> items = new ArrayList<>();
        for (FoodCheckin row : rows) {
            FoodSpot spot = spots.get(row.getSpotId());
            if (spot == null) {
                continue;
            }
            if (!word.isEmpty()) {
                String haystack = (nullToEmpty(spot.getName()) + " " + nullToEmpty(spot.getCity()) + " "
                        + nullToEmpty(row.getContent())).toLowerCase();
                if (!haystack.contains(word.toLowerCase())) {
                    continue;
                }
            }
            BlogUser author = authors.get(row.getUserId());
            items.add(new AdminFoodRow(
                    row.getId(),
                    spot.getId(),
                    nullToEmpty(spot.getName()),
                    nullToEmpty(spot.getCity()),
                    nullToEmpty(row.getVerdict()),
                    row.getRating(),
                    row.getContent(),
                    author == null ? "食客" : displayName(author),
                    nullToEmpty(row.getVisibility()),
                    row.getLikeCount() == null ? 0 : row.getLikeCount(),
                    row.getViewCount() == null ? 0 : row.getViewCount(),
                    row.getCreatedAt()));
        }
        return new AdminPage<>(total, safePage, safeSize, items);
    }

    public void updateFoodMetrics(String id, MetricsRequest request) {
        FoodCheckin row = foodCheckinMapper.selectById(id);
        if (row == null) {
            throw new IllegalArgumentException("打卡不存在");
        }
        LambdaUpdateWrapper<FoodCheckin> update = new LambdaUpdateWrapper<FoodCheckin>()
                .eq(FoodCheckin::getId, id);
        if (request != null && request.viewCount() != null) {
            update.set(FoodCheckin::getViewCount, Math.max(0, request.viewCount()));
        }
        if (request != null && request.likeCount() != null) {
            update.set(FoodCheckin::getLikeCount, (int) Math.max(0, request.likeCount()));
        }
        if (update.getSqlSet() != null && !update.getSqlSet().isEmpty()) {
            foodCheckinMapper.update(null, update);
        }
    }

    @Transactional
    public void deleteFood(String id) {
        FoodCheckin row = foodCheckinMapper.selectById(id);
        if (row == null) {
            throw new IllegalArgumentException("打卡不存在");
        }
        foodCheckinMapper.deleteById(id);
    }

    /* ---------- 数值维护：文章与曲目的阅读/点赞/播放量 ---------- */

    public void updateArticleMetrics(String id, MetricsRequest request) {
        Article row = articleMapper.selectById(id);
        if (row == null) {
            throw new IllegalArgumentException("文章不存在");
        }
        LambdaUpdateWrapper<Article> update = new LambdaUpdateWrapper<Article>()
                .eq(Article::getId, id);
        if (request != null && request.viewCount() != null) {
            update.set(Article::getViewCount, Math.max(0, request.viewCount()));
        }
        if (request != null && request.likeCount() != null) {
            update.set(Article::getLikeCount, Math.max(0, request.likeCount()));
        }
        if (update.getSqlSet() != null && !update.getSqlSet().isEmpty()) {
            articleMapper.update(null, update);
        }
    }

    public void updateMusicMetrics(String id, MetricsRequest request) {
        MusicTrack row = musicTrackMapper.selectById(id);
        if (row == null) {
            throw new IllegalArgumentException("曲目不存在");
        }
        LambdaUpdateWrapper<MusicTrack> update = new LambdaUpdateWrapper<MusicTrack>()
                .eq(MusicTrack::getId, id);
        if (request != null && request.playCount() != null) {
            update.set(MusicTrack::getPlayCount, Math.max(0, request.playCount()));
        }
        if (request != null && request.likeCount() != null) {
            update.set(MusicTrack::getLikeCount, Math.max(0, request.likeCount()));
        }
        if (update.getSqlSet() != null && !update.getSqlSet().isEmpty()) {
            musicTrackMapper.update(null, update);
        }
    }

    private Map<String, FoodSpot> spotMap(List<String> spotIds) {
        List<String> ids = spotIds.stream().filter(Objects::nonNull).distinct().toList();
        if (ids.isEmpty()) {
            return Map.of();
        }
        Map<String, FoodSpot> result = new HashMap<>();
        for (FoodSpot spot : foodSpotMapper.selectBatchIds(ids)) {
            result.put(spot.getId(), spot);
        }
        return result;
    }

    private Map<Long, BlogUser> userMap(List<Long> userIds) {
        List<Long> ids = userIds.stream().filter(Objects::nonNull).distinct().toList();
        if (ids.isEmpty()) {
            return Map.of();
        }
        Map<Long, BlogUser> result = new HashMap<>();
        for (BlogUser user : blogUserMapper.selectBatchIds(ids)) {
            result.put(user.getId(), user);
        }
        return result;
    }

    private String displayName(BlogUser user) {
        String nickname = user.getNickname() == null ? "" : user.getNickname().trim();
        return nickname.isEmpty() ? (user.getUsername() == null ? "" : user.getUsername().trim()) : nickname;
    }

    private String nullToEmpty(String value) {
        return value == null ? "" : value;
    }

    /**
     * 打卡记录：只读分页，keyword 搜昵称，按打卡日倒序。
     */
    public AdminPage<AdminCheckinRow> checkins(int page, int size, String keyword) {
        int safePage = Math.max(1, page);
        int safeSize = size <= 0 ? DEFAULT_SIZE : Math.min(size, MAX_SIZE);
        String word = keyword == null ? "" : keyword.trim();

        LambdaQueryWrapper<SiteCheckin> query = new LambdaQueryWrapper<>();
        if (!word.isEmpty()) {
            query.like(SiteCheckin::getNickname, word);
        }
        long total = checkinMapper.selectCount(query);

        LambdaQueryWrapper<SiteCheckin> pageQuery = new LambdaQueryWrapper<SiteCheckin>()
                .orderByDesc(SiteCheckin::getCheckinDate)
                .orderByDesc(SiteCheckin::getCreatedAt)
                .last("LIMIT " + safeSize + " OFFSET " + (long) (safePage - 1) * safeSize);
        if (!word.isEmpty()) {
            pageQuery.like(SiteCheckin::getNickname, word);
        }
        List<AdminCheckinRow> items = checkinMapper.selectList(pageQuery).stream()
                .map(row -> new AdminCheckinRow(
                        row.getId(),
                        row.getVisitorId(),
                        row.getNickname(),
                        row.getCheckinDate(),
                        row.getStreak(),
                        row.getNote(),
                        row.getCreatedAt()))
                .toList();
        return new AdminPage<>(total, safePage, safeSize, items);
    }

    public void updateMomentStatus(String id, int status) {
        int safe = normalizeStatus(status);
        Moment row = momentMapper.selectById(id);
        if (row == null) {
            throw new IllegalArgumentException("动态不存在");
        }
        momentMapper.update(null, new LambdaUpdateWrapper<Moment>()
                .eq(Moment::getId, id)
                .set(Moment::getStatus, safe));
    }

    @Transactional
    public void deleteMoment(String id) {
        Moment row = momentMapper.selectById(id);
        if (row == null) {
            throw new IllegalArgumentException("动态不存在");
        }
        momentMapper.deleteById(id);
        commentMapper.delete(new LambdaQueryWrapper<MomentComment>()
                .eq(MomentComment::getTargetType, TARGET_TYPE_MOMENT)
                .eq(MomentComment::getTargetId, id));
        likeMapper.delete(new LambdaQueryWrapper<MomentLike>()
                .eq(MomentLike::getTargetType, TARGET_TYPE_MOMENT)
                .eq(MomentLike::getTargetId, id));
    }

    public void updateCommentStatus(String id, int status) {
        int safe = normalizeStatus(status);
        MomentComment row = commentMapper.selectById(id);
        if (row == null) {
            throw new IllegalArgumentException("评论不存在");
        }
        commentMapper.update(null, new LambdaUpdateWrapper<MomentComment>()
                .eq(MomentComment::getId, id)
                .set(MomentComment::getStatus, safe));
    }

    public void updateBarrageStatus(String id, int status) {
        int safe = normalizeStatus(status);
        SiteBarrage row = barrageMapper.selectById(id);
        if (row == null) {
            throw new IllegalArgumentException("弹幕不存在");
        }
        barrageMapper.update(null, new LambdaUpdateWrapper<SiteBarrage>()
                .eq(SiteBarrage::getId, id)
                .set(SiteBarrage::getStatus, safe));
    }

    @Transactional
    public void deleteComment(String id) {
        MomentComment row = commentMapper.selectById(id);
        if (row == null) {
            throw new IllegalArgumentException("评论不存在");
        }
        commentMapper.deleteById(id);
        if (row.getRootId() == null) {
            commentMapper.delete(new LambdaQueryWrapper<MomentComment>().eq(MomentComment::getRootId, id));
        }
    }

    public void deleteBarrage(String id) {
        SiteBarrage row = barrageMapper.selectById(id);
        if (row == null) {
            throw new IllegalArgumentException("弹幕不存在");
        }
        barrageMapper.deleteById(id);
    }

    private int normalizeStatus(int status) {
        if (status != 0 && status != 1) {
            throw new IllegalArgumentException("状态只能是 0（隐藏）或 1（展示）");
        }
        return status;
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
}
