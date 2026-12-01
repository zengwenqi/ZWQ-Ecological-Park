package com.agenthub.blog.service;

import com.agenthub.blog.common.id.Ulid;
import com.agenthub.blog.common.rate.RateLimiter;
import com.agenthub.blog.dto.FoodAlbumItem;
import com.agenthub.blog.dto.FoodAlbumPage;
import com.agenthub.blog.dto.FoodCheckinRequest;
import com.agenthub.blog.dto.FoodCheckinView;
import com.agenthub.blog.dto.FoodCityView;
import com.agenthub.blog.dto.FoodLikeState;
import com.agenthub.blog.dto.FoodMediaView;
import com.agenthub.blog.dto.FoodPage;
import com.agenthub.blog.dto.FoodSpotInput;
import com.agenthub.blog.dto.FoodSpotSummary;
import com.agenthub.blog.dto.FoodSpotView;
import com.agenthub.blog.dto.FoodStatsView;
import com.agenthub.blog.dto.FoodWantView;
import com.agenthub.blog.entity.BlogUser;
import com.agenthub.blog.entity.FoodCheckin;
import com.agenthub.blog.entity.FoodLike;
import com.agenthub.blog.entity.FoodSpot;
import com.agenthub.blog.entity.FoodWant;
import com.agenthub.blog.mapper.BlogUserMapper;
import com.agenthub.blog.mapper.FoodCheckinMapper;
import com.agenthub.blog.mapper.FoodLikeMapper;
import com.agenthub.blog.mapper.FoodSpotMapper;
import com.agenthub.blog.mapper.FoodWantMapper;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 食记：好店 / 踩雷打卡 + 点赞 + 待打卡清单。
 *
 * <p>身份统一走登录用户（{@code blog_user}），公共流只暴露 visibility=public 的记录，
 * 私有记录仅在本人空间与本人详情页可见。</p>
 */
@Service
public class FoodService {

    private static final String GOOD = "good";
    private static final String BAD = "bad";
    private static final String PUBLIC = "public";
    private static final String PRIVATE = "private";
    private static final Set<String> VERDICTS = Set.of(GOOD, BAD);
    private static final Set<String> VISIBILITIES = Set.of(PUBLIC, PRIVATE);
    private static final Set<String> MEDIA_TYPES = Set.of("image", "video");

    private static final int DEFAULT_SIZE = 12;
    private static final int MAX_SIZE = 50;
    private static final int MAX_MEDIA = 9;
    private static final int MAX_URL = 500;
    private static final int MAX_CONTENT = 1000;

    private static final Duration POST_WINDOW = Duration.ofHours(1);

    private final FoodSpotMapper spotMapper;
    private final FoodCheckinMapper checkinMapper;
    private final FoodLikeMapper likeMapper;
    private final FoodWantMapper wantMapper;
    private final BlogUserMapper userMapper;
    private final SensitiveWordFilter sensitiveWordFilter;
    private final RateLimiter rateLimiter;
    private final ObjectMapper objectMapper;

    public FoodService(FoodSpotMapper spotMapper,
                       FoodCheckinMapper checkinMapper,
                       FoodLikeMapper likeMapper,
                       FoodWantMapper wantMapper,
                       BlogUserMapper userMapper,
                       SensitiveWordFilter sensitiveWordFilter,
                       RateLimiter rateLimiter,
                       ObjectMapper objectMapper) {
        this.spotMapper = spotMapper;
        this.checkinMapper = checkinMapper;
        this.likeMapper = likeMapper;
        this.wantMapper = wantMapper;
        this.userMapper = userMapper;
        this.sensitiveWordFilter = sensitiveWordFilter;
        this.rateLimiter = rateLimiter;
        this.objectMapper = objectMapper;
    }

    /* ---------- 公共广场 ---------- */

    public FoodPage feed(String verdict, String city, int page, int size, String sort, Long viewerId) {
        int safePage = Math.max(1, page);
        int safeSize = size <= 0 ? DEFAULT_SIZE : Math.min(size, MAX_SIZE);

        LambdaQueryWrapper<FoodCheckin> query = new LambdaQueryWrapper<FoodCheckin>()
                .eq(FoodCheckin::getVisibility, PUBLIC);
        if (verdict != null && VERDICTS.contains(verdict)) {
            query.eq(FoodCheckin::getVerdict, verdict);
        }
        String cityFilter = trim(city);
        if (!cityFilter.isEmpty()) {
            List<String> citySpotIds = spotIdsOfCity(cityFilter);
            if (citySpotIds.isEmpty()) {
                return new FoodPage(0, safePage, safeSize, List.of());
            }
            query.in(FoodCheckin::getSpotId, citySpotIds);
        }
        // hot=热榜（点赞优先，阅读量兜底），默认按时间倒序
        if ("hot".equalsIgnoreCase(sort == null ? "" : sort.trim())) {
            query.orderByDesc(FoodCheckin::getLikeCount)
                    .orderByDesc(FoodCheckin::getViewCount)
                    .orderByDesc(FoodCheckin::getId);
        } else {
            query.orderByDesc(FoodCheckin::getCreatedAt)
                    .orderByDesc(FoodCheckin::getId);
        }
        long total = checkinMapper.selectCount(query);
        List<FoodCheckin> rows = checkinMapper.selectList(query
                .last("LIMIT " + safeSize + " OFFSET " + (long) (safePage - 1) * safeSize));
        return new FoodPage(total, safePage, safeSize, toViews(rows, viewerId));
    }

    /** 公开打卡涉及的城市，带记录数与店铺数，广场顶部按热度排序展示。 */
    public List<FoodCityView> cities() {
        Map<String, long[]> bySpot = publicCheckinCountBySpot();
        if (bySpot.isEmpty()) {
            return List.of();
        }
        Map<String, FoodSpot> spots = spotMap(new ArrayList<>(bySpot.keySet()));
        Map<String, long[]> byCity = new LinkedHashMap<>();
        for (Map.Entry<String, long[]> entry : bySpot.entrySet()) {
            FoodSpot spot = spots.get(entry.getKey());
            if (spot == null) {
                continue;
            }
            String city = trim(spot.getCity());
            if (city.isEmpty()) {
                continue;
            }
            long[] cell = byCity.computeIfAbsent(city, key -> new long[2]);
            cell[0] += entry.getValue()[0];
            cell[1] += 1;
        }
        return byCity.entrySet().stream()
                .map(entry -> new FoodCityView(entry.getKey(), entry.getValue()[0], entry.getValue()[1]))
                .sorted(Comparator.comparingLong(FoodCityView::count).reversed()
                        .thenComparing(FoodCityView::city))
                .toList();
    }

    /** 店铺总览：所有有公开打卡的店，聚合推荐/踩雷数、均分、封面与最近一次记录。 */
    public List<FoodSpotSummary> spotOverview(String city, String keyword) {
        Map<String, long[]> counts = new HashMap<>();
        Map<String, Double> ratings = new HashMap<>();
        Map<String, LocalDateTime> lastAt = new HashMap<>();
        List<Map<String, Object>> rows = checkinMapper.selectMaps(new QueryWrapper<FoodCheckin>()
                .select("spot_id AS sid",
                        "COUNT(*) AS cnt",
                        "SUM(CASE WHEN verdict = 'good' THEN 1 ELSE 0 END) AS good_cnt",
                        "SUM(CASE WHEN verdict = 'bad' THEN 1 ELSE 0 END) AS bad_cnt",
                        "AVG(rating) AS avg_rating",
                        "MAX(created_at) AS last_at")
                .eq("visibility", PUBLIC)
                .groupBy("spot_id"));
        for (Map<String, Object> row : rows) {
            Object sid = row.get("sid");
            if (sid == null) {
                continue;
            }
            String id = String.valueOf(sid);
            counts.put(id, new long[]{
                    longOf(row.get("cnt")),
                    longOf(row.get("good_cnt")),
                    longOf(row.get("bad_cnt"))});
            Object avg = row.get("avg_rating");
            if (avg instanceof Number number && number.doubleValue() > 0) {
                ratings.put(id, Math.round(number.doubleValue() * 10) / 10.0);
            }
            LocalDateTime at = toDateTime(row.get("last_at"));
            if (at != null) {
                lastAt.put(id, at);
            }
        }
        if (counts.isEmpty()) {
            return List.of();
        }
        Map<String, FoodSpot> spots = spotMap(new ArrayList<>(counts.keySet()));
        Map<String, FoodCheckin> latest = latestPublicCheckins();
        String cityFilter = trim(city);
        String keywordFilter = trim(keyword).toLowerCase();

        List<FoodSpotSummary> result = new ArrayList<>();
        for (Map.Entry<String, long[]> entry : counts.entrySet()) {
            FoodSpot spot = spots.get(entry.getKey());
            if (spot == null) {
                continue;
            }
            if (!cityFilter.isEmpty() && !cityFilter.equals(trim(spot.getCity()))) {
                continue;
            }
            if (!keywordFilter.isEmpty()) {
                String haystack = (trim(spot.getName()) + " " + trim(spot.getAddress()) + " "
                        + trim(spot.getCategory())).toLowerCase();
                if (!haystack.contains(keywordFilter)) {
                    continue;
                }
            }
            FoodCheckin recent = latest.get(spot.getId());
            FoodMediaView cover = recent == null || readMedia(recent.getMedia()).isEmpty()
                    ? null : readMedia(recent.getMedia()).get(0);
            result.add(new FoodSpotSummary(
                    spot.getId(),
                    nullToEmpty(spot.getName()),
                    nullToEmpty(spot.getAddress()),
                    nullToEmpty(spot.getCity()),
                    spot.getLatitude(),
                    spot.getLongitude(),
                    nullToEmpty(spot.getCategory()),
                    spot.getPricePerPerson(),
                    entry.getValue()[1],
                    entry.getValue()[2],
                    entry.getValue()[0],
                    ratings.get(spot.getId()),
                    cover == null ? "" : cover.url(),
                    cover == null ? "" : cover.type(),
                    recent == null ? "" : nullToEmpty(recent.getVerdict()),
                    lastAt.getOrDefault(spot.getId(), recent == null ? null : recent.getCreatedAt())));
        }
        result.sort(Comparator.comparingLong(FoodSpotSummary::checkinCount).reversed()
                .thenComparing(summary -> summary.lastAt() == null ? LocalDateTime.MIN : summary.lastAt(),
                        Comparator.reverseOrder()));
        return result.size() > 300 ? result.subList(0, 300) : result;
    }

    /** 单店公开打卡流：地图/店铺卡片点开后的「这家店的记录」。 */
    public List<FoodCheckinView> spotCheckins(String spotId, Long viewerId) {
        if (spotId == null || spotId.isBlank()) {
            return List.of();
        }
        List<FoodCheckin> rows = checkinMapper.selectList(new LambdaQueryWrapper<FoodCheckin>()
                .eq(FoodCheckin::getSpotId, spotId)
                .eq(FoodCheckin::getVisibility, PUBLIC)
                .orderByDesc(FoodCheckin::getCreatedAt)
                .last("LIMIT 20"));
        return toViews(rows, viewerId);
    }

    /** 我的相册：把自己所有打卡里的图片与视频摊平成一条时间线，分页交给前端累积。 */
    public FoodAlbumPage album(Long userId, String type, int page, int size) {
        int safePage = Math.max(1, page);
        int safeSize = size <= 0 ? 60 : Math.min(size, 120);
        String typeFilter = type == null ? "" : type.trim().toLowerCase();
        List<FoodCheckin> rows = checkinMapper.selectList(new LambdaQueryWrapper<FoodCheckin>()
                .eq(FoodCheckin::getUserId, userId)
                .orderByDesc(FoodCheckin::getCreatedAt)
                .last("LIMIT 600"));
        if (rows.isEmpty()) {
            return new FoodAlbumPage(0, safePage, safeSize, List.of());
        }
        Map<String, FoodSpot> spots = spotMap(rows.stream().map(FoodCheckin::getSpotId).toList());
        List<FoodAlbumItem> all = new ArrayList<>();
        for (FoodCheckin row : rows) {
            FoodSpot spot = spots.get(row.getSpotId());
            if (spot == null) {
                continue;
            }
            for (FoodMediaView media : readMedia(row.getMedia())) {
                if (!typeFilter.isEmpty() && !typeFilter.equals(media.type())) {
                    continue;
                }
                all.add(new FoodAlbumItem(
                        row.getId(),
                        media.type(),
                        media.url(),
                        spot.getId(),
                        nullToEmpty(spot.getName()),
                        nullToEmpty(spot.getCity()),
                        nullToEmpty(spot.getCategory()),
                        nullToEmpty(row.getVerdict()),
                        nullToEmpty(row.getVisibility()),
                        row.getCreatedAt()));
            }
        }
        int from = Math.min(all.size(), (safePage - 1) * safeSize);
        int to = Math.min(all.size(), from + safeSize);
        return new FoodAlbumPage(all.size(), safePage, safeSize, all.subList(from, to));
    }

    public FoodCheckinView detail(String id, Long viewerId) {
        FoodCheckin row = requireVisible(id, viewerId);
        bumpViews(row);
        return toViews(List.of(row), viewerId).get(0);
    }

    /** 阅读量 +1：尽力而为，失败不影响详情返回；返回值带上本次阅读 */
    private void bumpViews(FoodCheckin row) {
        try {
            checkinMapper.update(null, new LambdaUpdateWrapper<FoodCheckin>()
                    .eq(FoodCheckin::getId, row.getId())
                    .setSql("view_count = view_count + 1"));
        } catch (RuntimeException ignored) {
            // 计数失败不影响阅读
        }
        row.setViewCount((row.getViewCount() == null ? 0 : row.getViewCount()) + 1);
    }

    /* ---------- 我的空间 ---------- */

    public FoodPage mine(Long userId, String verdict, int page, int size) {
        int safePage = Math.max(1, page);
        int safeSize = size <= 0 ? DEFAULT_SIZE : Math.min(size, MAX_SIZE);
        LambdaQueryWrapper<FoodCheckin> query = new LambdaQueryWrapper<FoodCheckin>()
                .eq(FoodCheckin::getUserId, userId);
        if (verdict != null && VERDICTS.contains(verdict)) {
            query.eq(FoodCheckin::getVerdict, verdict);
        }
        long total = checkinMapper.selectCount(query);
        List<FoodCheckin> rows = checkinMapper.selectList(query
                .orderByDesc(FoodCheckin::getCreatedAt)
                .orderByDesc(FoodCheckin::getId)
                .last("LIMIT " + safeSize + " OFFSET " + (long) (safePage - 1) * safeSize));
        return new FoodPage(total, safePage, safeSize, toViews(rows, userId));
    }

    public List<FoodWantView> wants(Long userId) {
        List<FoodWant> rows = wantMapper.selectList(new LambdaQueryWrapper<FoodWant>()
                .eq(FoodWant::getUserId, userId)
                .orderByDesc(FoodWant::getCreatedAt)
                .last("LIMIT 200"));
        if (rows.isEmpty()) {
            return List.of();
        }
        Map<String, FoodSpot> spots = spotMap(rows.stream().map(FoodWant::getSpotId).toList());
        Map<String, String> sourceAuthors = sourceAuthors(rows);
        List<FoodWantView> views = new ArrayList<>(rows.size());
        for (FoodWant row : rows) {
            FoodSpot spot = spots.get(row.getSpotId());
            if (spot == null) {
                continue;
            }
            views.add(new FoodWantView(
                    row.getId(),
                    toSpotView(spot),
                    row.getSourceCheckinId(),
                    sourceAuthors.getOrDefault(row.getSourceCheckinId(), ""),
                    row.getNote(),
                    row.getCreatedAt()));
        }
        return views;
    }

    /* ---------- 写入 ---------- */

    @Transactional
    public FoodCheckinView create(FoodCheckinRequest request, Long userId) {
        if (request == null) {
            throw new IllegalArgumentException("请填写打卡内容");
        }
        String verdict = normalizeVerdict(request.verdict());
        String visibility = normalizeVisibility(request.visibility());
        Integer rating = normalizeRating(request.rating());
        String content = normalizeContent(request.content());
        List<FoodMediaView> media = normalizeMedia(request.media());
        FoodSpot spot = resolveSpot(request.spot(), userId);
        if (sensitiveWordFilter.hit(spot.getName()) != null || sensitiveWordFilter.hit(content) != null) {
            throw new IllegalArgumentException("内容包含不适合发布的内容，请修改后再试");
        }
        rateLimiter.check("food", "user", String.valueOf(userId), 30, POST_WINDOW, "打卡有点频繁，歇一会儿再发");

        FoodCheckin row = new FoodCheckin();
        row.setId(Ulid.generate());
        row.setSpotId(spot.getId());
        row.setUserId(userId);
        row.setVerdict(verdict);
        row.setRating(rating);
        row.setContent(content.isEmpty() ? null : content);
        row.setMedia(media.isEmpty() ? null : writeMedia(media));
        row.setVisibility(visibility);
        row.setLikeCount(0);
        row.setWantCount(0);
        row.setViewCount(0L);
        row.setCreatedAt(LocalDateTime.now());
        checkinMapper.insert(row);
        // 打卡了某家店，就把这家店从自己的待打卡清单里移除——「去了」即是转正
        boolean fromWant = wantMapper.delete(new LambdaQueryWrapper<FoodWant>()
                .eq(FoodWant::getUserId, userId)
                .eq(FoodWant::getSpotId, spot.getId())) > 0;
        return toViews(List.of(row), userId, fromWant).get(0);
    }

    @Transactional
    public FoodCheckinView update(String id, FoodCheckinRequest request, Long userId) {
        FoodCheckin row = checkinMapper.selectById(id);
        if (row == null || !Objects.equals(row.getUserId(), userId)) {
            throw new IllegalArgumentException("只能修改自己的打卡");
        }
        if (request == null) {
            throw new IllegalArgumentException("请填写打卡内容");
        }
        row.setVerdict(normalizeVerdict(request.verdict()));
        row.setRating(normalizeRating(request.rating()));
        String content = normalizeContent(request.content());
        row.setContent(content.isEmpty() ? null : content);
        List<FoodMediaView> media = normalizeMedia(request.media());
        row.setMedia(media.isEmpty() ? null : writeMedia(media));
        row.setVisibility(normalizeVisibility(request.visibility()));
        // 编辑时同步店铺信息（店名/地址/坐标等），否则改了地址或重新打点都不会落库
        if (request.spot() != null) {
            FoodSpot spot = resolveSpot(request.spot(), userId);
            row.setSpotId(spot.getId());
        }
        checkinMapper.updateById(row);
        return toViews(List.of(row), userId).get(0);
    }

    @Transactional
    public void delete(String id, Long userId) {
        FoodCheckin row = checkinMapper.selectById(id);
        if (row == null || !Objects.equals(row.getUserId(), userId)) {
            throw new IllegalArgumentException("只能删除自己的打卡");
        }
        checkinMapper.deleteById(id);
    }

    @Transactional
    public FoodLikeState like(String checkinId, Long userId) {
        FoodCheckin row = requireVisible(checkinId, userId);
        boolean exists = likeMapper.selectCount(new LambdaQueryWrapper<FoodLike>()
                .eq(FoodLike::getCheckinId, row.getId())
                .eq(FoodLike::getUserId, userId)) > 0;
        if (!exists) {
            FoodLike like = new FoodLike();
            like.setId(Ulid.generate());
            like.setCheckinId(row.getId());
            like.setUserId(userId);
            like.setCreatedAt(LocalDateTime.now());
            try {
                likeMapper.insert(like);
                bumpLikeCount(row.getId(), 1);
            } catch (DuplicateKeyException ignored) {
                // 并发重复点赞，唯一索引兜底
            }
        }
        return new FoodLikeState(currentLikeCount(row.getId()), true);
    }

    @Transactional
    public FoodLikeState unlike(String checkinId, Long userId) {
        int removed = likeMapper.delete(new LambdaQueryWrapper<FoodLike>()
                .eq(FoodLike::getCheckinId, checkinId)
                .eq(FoodLike::getUserId, userId));
        if (removed > 0) {
            bumpLikeCount(checkinId, -1);
        }
        return new FoodLikeState(currentLikeCount(checkinId), false);
    }

    /** 点赞冗余列 ±delta；0 下限保护 */
    private void bumpLikeCount(String checkinId, int delta) {
        try {
            checkinMapper.update(null, new LambdaUpdateWrapper<FoodCheckin>()
                    .eq(FoodCheckin::getId, checkinId)
                    .setSql("like_count = GREATEST(like_count + (" + delta + "), 0)"));
        } catch (RuntimeException ignored) {
            // 冗余列同步失败不影响点赞明细
        }
    }

    @Transactional
    public FoodWantView want(String checkinId, String spotId, String note, Long userId) {
        String resolvedSpot = spotId;
        if (checkinId != null && !checkinId.isBlank()) {
            FoodCheckin source = requireVisible(checkinId, userId);
            resolvedSpot = source.getSpotId();
        }
        if (resolvedSpot == null || resolvedSpot.isBlank()) {
            throw new IllegalArgumentException("请选择要加入的店铺");
        }
        FoodSpot spot = spotMapper.selectById(resolvedSpot);
        if (spot == null) {
            throw new IllegalArgumentException("店铺不存在");
        }
        FoodWant existing = wantMapper.selectOne(new LambdaQueryWrapper<FoodWant>()
                .eq(FoodWant::getUserId, userId)
                .eq(FoodWant::getSpotId, spot.getId())
                .last("LIMIT 1"));
        if (existing != null) {
            return toWantView(existing, spot);
        }
        FoodWant row = new FoodWant();
        row.setId(Ulid.generate());
        row.setUserId(userId);
        row.setSpotId(spot.getId());
        row.setSourceCheckinId(checkinId == null || checkinId.isBlank() ? null : checkinId);
        row.setNote(note == null ? null : note.trim());
        row.setCreatedAt(LocalDateTime.now());
        wantMapper.insert(row);
        return toWantView(row, spot);
    }

    @Transactional
    public void removeWant(String id, Long userId) {
        wantMapper.delete(new LambdaQueryWrapper<FoodWant>()
                .eq(FoodWant::getId, id)
                .eq(FoodWant::getUserId, userId));
    }

    public FoodStatsView stats(Long viewerId) {
        long spotCount = spotMapper.selectCount(new LambdaQueryWrapper<>());
        LambdaQueryWrapper<FoodCheckin> good = new LambdaQueryWrapper<FoodCheckin>()
                .eq(FoodCheckin::getVisibility, PUBLIC).eq(FoodCheckin::getVerdict, GOOD);
        LambdaQueryWrapper<FoodCheckin> bad = new LambdaQueryWrapper<FoodCheckin>()
                .eq(FoodCheckin::getVisibility, PUBLIC).eq(FoodCheckin::getVerdict, BAD);
        long wantCount = wantMapper.selectCount(new LambdaQueryWrapper<>());
        long mineGood = viewerId == null ? 0 : checkinMapper.selectCount(new LambdaQueryWrapper<FoodCheckin>()
                .eq(FoodCheckin::getUserId, viewerId).eq(FoodCheckin::getVerdict, GOOD));
        long mineBad = viewerId == null ? 0 : checkinMapper.selectCount(new LambdaQueryWrapper<FoodCheckin>()
                .eq(FoodCheckin::getUserId, viewerId).eq(FoodCheckin::getVerdict, BAD));
        long mineWant = viewerId == null ? 0 : wantMapper.selectCount(new LambdaQueryWrapper<FoodWant>()
                .eq(FoodWant::getUserId, viewerId));
        return new FoodStatsView(spotCount, checkinMapper.selectCount(good), checkinMapper.selectCount(bad),
                wantCount, mineGood, mineBad, mineWant);
    }

    /* ---------- 组装视图 ---------- */

    private List<FoodCheckinView> toViews(List<FoodCheckin> rows, Long viewerId) {
        return toViews(rows, viewerId, false);
    }

    private List<FoodCheckinView> toViews(List<FoodCheckin> rows, Long viewerId, boolean fromWant) {
        if (rows.isEmpty()) {
            return List.of();
        }
        Map<String, FoodSpot> spots = spotMap(rows.stream().map(FoodCheckin::getSpotId).toList());
        Map<Long, BlogUser> authors = authorMap(rows.stream().map(FoodCheckin::getUserId).toList());
        List<String> ids = rows.stream().map(FoodCheckin::getId).toList();

        Map<String, Long> wantCounts = countMap(wantMapper.selectMaps(new QueryWrapper<FoodWant>()
                .select("source_checkin_id AS tid", "COUNT(*) AS cnt")
                .in("source_checkin_id", ids)
                .groupBy("source_checkin_id")));

        Set<String> likedIds = new HashSet<>();
        Set<String> wantedSpots = new HashSet<>();
        if (viewerId != null) {
            likeMapper.selectList(new LambdaQueryWrapper<FoodLike>()
                            .eq(FoodLike::getUserId, viewerId)
                            .in(FoodLike::getCheckinId, ids))
                    .forEach(like -> likedIds.add(like.getCheckinId()));
            List<String> spotIds = spots.keySet().stream().toList();
            if (!spotIds.isEmpty()) {
                wantMapper.selectList(new LambdaQueryWrapper<FoodWant>()
                                .eq(FoodWant::getUserId, viewerId)
                                .in(FoodWant::getSpotId, spotIds))
                        .forEach(want -> wantedSpots.add(want.getSpotId()));
            }
        }

        List<FoodCheckinView> views = new ArrayList<>(rows.size());
        for (FoodCheckin row : rows) {
            FoodSpot spot = spots.get(row.getSpotId());
            if (spot == null) {
                continue;
            }
            BlogUser author = authors.get(row.getUserId());
            boolean mine = viewerId != null && Objects.equals(row.getUserId(), viewerId);
            views.add(new FoodCheckinView(
                    row.getId(),
                    toSpotView(spot),
                    row.getVerdict(),
                    row.getRating(),
                    row.getContent(),
                    readMedia(row.getMedia()),
                    row.getVisibility(),
                    safeInt(row.getLikeCount()),
                    wantCounts.getOrDefault(row.getId(), 0L),
                    row.getViewCount() == null ? 0 : row.getViewCount(),
                    likedIds.contains(row.getId()),
                    wantedSpots.contains(spot.getId()),
                    mine,
                    author == null ? "食客" : displayName(author),
                    author == null ? "" : nullToEmpty(author.getAvatarUrl()),
                    row.getCreatedAt(),
                    fromWant));
        }
        return views;
    }

    private FoodWantView toWantView(FoodWant row, FoodSpot spot) {
        String author = "";
        if (row.getSourceCheckinId() != null) {
            FoodCheckin source = checkinMapper.selectById(row.getSourceCheckinId());
            if (source != null) {
                BlogUser user = userMapper.selectById(source.getUserId());
                author = user == null ? "" : displayName(user);
            }
        }
        return new FoodWantView(row.getId(), toSpotView(spot), row.getSourceCheckinId(), author,
                row.getNote(), row.getCreatedAt());
    }

    private Map<String, String> sourceAuthors(List<FoodWant> rows) {
        List<String> ids = rows.stream().map(FoodWant::getSourceCheckinId)
                .filter(Objects::nonNull).distinct().toList();
        if (ids.isEmpty()) {
            return Map.of();
        }
        List<FoodCheckin> sources = checkinMapper.selectBatchIds(ids);
        Map<Long, BlogUser> users = authorMap(sources.stream().map(FoodCheckin::getUserId).toList());
        Map<String, String> result = new HashMap<>();
        for (FoodCheckin source : sources) {
            BlogUser user = users.get(source.getUserId());
            result.put(source.getId(), user == null ? "" : displayName(user));
        }
        return result;
    }

    private Map<String, FoodSpot> spotMap(List<String> spotIds) {
        List<String> ids = spotIds.stream().filter(Objects::nonNull).distinct().toList();
        if (ids.isEmpty()) {
            return Map.of();
        }
        return spotMapper.selectBatchIds(ids).stream()
                .collect(Collectors.toMap(FoodSpot::getId, spot -> spot, (a, b) -> a));
    }

    private Map<Long, BlogUser> authorMap(List<Long> userIds) {
        List<Long> ids = userIds.stream().filter(Objects::nonNull).distinct().toList();
        if (ids.isEmpty()) {
            return Map.of();
        }
        return userMapper.selectBatchIds(ids).stream()
                .collect(Collectors.toMap(BlogUser::getId, user -> user, (a, b) -> a));
    }

    /* ---------- 聚合辅助 ---------- */

    /** spotId -> [公开打卡数] */
    private Map<String, long[]> publicCheckinCountBySpot() {
        Map<String, long[]> result = new HashMap<>();
        List<Map<String, Object>> rows = checkinMapper.selectMaps(new QueryWrapper<FoodCheckin>()
                .select("spot_id AS sid", "COUNT(*) AS cnt")
                .eq("visibility", PUBLIC)
                .groupBy("spot_id"));
        for (Map<String, Object> row : rows) {
            Object sid = row.get("sid");
            if (sid != null) {
                result.put(String.valueOf(sid), new long[]{longOf(row.get("cnt"))});
            }
        }
        return result;
    }

    /** 最近 600 条公开打卡，按店铺取最新一条，用于封面与最近口味。 */
    private Map<String, FoodCheckin> latestPublicCheckins() {
        List<FoodCheckin> rows = checkinMapper.selectList(new LambdaQueryWrapper<FoodCheckin>()
                .eq(FoodCheckin::getVisibility, PUBLIC)
                .orderByDesc(FoodCheckin::getCreatedAt)
                .last("LIMIT 600"));
        Map<String, FoodCheckin> result = new HashMap<>();
        for (FoodCheckin row : rows) {
            result.putIfAbsent(row.getSpotId(), row);
        }
        return result;
    }

    private List<String> spotIdsOfCity(String city) {
        return spotMapper.selectList(new LambdaQueryWrapper<FoodSpot>()
                        .eq(FoodSpot::getCity, city))
                .stream().map(FoodSpot::getId).toList();
    }

    private long longOf(Object value) {
        return value instanceof Number number ? number.longValue() : 0L;
    }

    private LocalDateTime toDateTime(Object value) {
        if (value instanceof LocalDateTime time) {
            return time;
        }
        if (value instanceof java.sql.Timestamp timestamp) {
            return timestamp.toLocalDateTime();
        }
        return null;
    }

    private Map<String, Long> countMap(List<Map<String, Object>> rows) {        Map<String, Long> result = new HashMap<>();
        for (Map<String, Object> row : rows) {
            Object id = row.get("tid");
            Object count = row.get("cnt");
            if (id != null && count instanceof Number number) {
                result.put(String.valueOf(id), number.longValue());
            }
        }
        return result;
    }

    /** 冗余列为准的点赞数；行不存在时回退明细行数 */
    private long currentLikeCount(String checkinId) {
        FoodCheckin row = checkinMapper.selectById(checkinId);
        if (row != null && row.getLikeCount() != null) {
            return row.getLikeCount();
        }
        return likeMapper.selectCount(new LambdaQueryWrapper<FoodLike>()
                .eq(FoodLike::getCheckinId, checkinId));
    }

    /* ---------- 校验与归一化 ---------- */

    private FoodCheckin requireVisible(String id, Long viewerId) {
        FoodCheckin row = id == null || id.isBlank() ? null : checkinMapper.selectById(id);
        if (row == null) {
            throw new IllegalArgumentException("打卡不存在");
        }
        boolean isPublic = PUBLIC.equals(row.getVisibility());
        boolean mine = viewerId != null && Objects.equals(row.getUserId(), viewerId);
        if (!isPublic && !mine) {
            throw new IllegalArgumentException("这条打卡是私有的");
        }
        return row;
    }

    private FoodSpot resolveSpot(FoodSpotInput input, Long userId) {
        if (input == null) {
            throw new IllegalArgumentException("请填写店铺信息");
        }
        if (input.id() != null && !input.id().isBlank()) {
            FoodSpot existing = spotMapper.selectById(input.id());
            if (existing != null) {
                applySpotFields(existing, input);
                spotMapper.updateById(existing);
                return existing;
            }
        }
        String name = trim(input.name());
        if (name.isEmpty()) {
            throw new IllegalArgumentException("请填写店名");
        }
        if (name.length() > 80) {
            throw new IllegalArgumentException("店名最多 80 个字");
        }
        String city = trim(input.city());
        String address = trim(input.address());

        LambdaQueryWrapper<FoodSpot> query = new LambdaQueryWrapper<FoodSpot>()
                .eq(FoodSpot::getName, name);
        if (!city.isEmpty()) {
            query.eq(FoodSpot::getCity, city);
        }
        if (!address.isEmpty()) {
            query.eq(FoodSpot::getAddress, address);
        }
        FoodSpot existing = spotMapper.selectOne(query.last("LIMIT 1"));
        if (existing != null) {
            applySpotFields(existing, input);
            spotMapper.updateById(existing);
            return existing;
        }

        FoodSpot spot = new FoodSpot();
        spot.setId(Ulid.generate());
        spot.setUserId(userId);
        spot.setName(name);
        applySpotFields(spot, input);
        spot.setCreatedAt(LocalDateTime.now());
        spotMapper.insert(spot);
        return spot;
    }

    private void applySpotFields(FoodSpot spot, FoodSpotInput input) {
        if (input.name() != null && !input.name().isBlank()) {
            spot.setName(input.name().trim());
        }
        if (input.address() != null && !input.address().isBlank()) {
            spot.setAddress(input.address().trim());
        }
        if (input.city() != null && !input.city().isBlank()) {
            spot.setCity(input.city().trim());
        }
        if (input.latitude() != null) {
            spot.setLatitude(input.latitude());
        }
        if (input.longitude() != null) {
            spot.setLongitude(input.longitude());
        }
        if (input.category() != null && !input.category().isBlank()) {
            spot.setCategory(input.category().trim());
        }
        if (input.pricePerPerson() != null && input.pricePerPerson() >= 0) {
            spot.setPricePerPerson(input.pricePerPerson());
        }
    }

    private String normalizeVerdict(String value) {
        String verdict = value == null ? GOOD : value.trim().toLowerCase();
        if (!VERDICTS.contains(verdict)) {
            throw new IllegalArgumentException("只能标记为推荐或踩雷");
        }
        return verdict;
    }

    private String normalizeVisibility(String value) {
        String visibility = value == null || value.isBlank() ? PUBLIC : value.trim().toLowerCase();
        if (!VISIBILITIES.contains(visibility)) {
            throw new IllegalArgumentException("可见范围只能是公开或私有");
        }
        return visibility;
    }

    private Integer normalizeRating(Integer rating) {
        if (rating == null) {
            return null;
        }
        if (rating < 1 || rating > 5) {
            throw new IllegalArgumentException("评分只能是 1 到 5 星");
        }
        return rating;
    }

    private String normalizeContent(String content) {
        String value = content == null ? "" : content.trim();
        if (value.length() > MAX_CONTENT) {
            throw new IllegalArgumentException("文字最多 " + MAX_CONTENT + " 字");
        }
        return value;
    }

    private List<FoodMediaView> normalizeMedia(List<FoodMediaView> media) {
        if (media == null || media.isEmpty()) {
            return List.of();
        }
        if (media.size() > MAX_MEDIA) {
            throw new IllegalArgumentException("最多 " + MAX_MEDIA + " 个图片或视频");
        }
        LinkedHashSet<String> seen = new LinkedHashSet<>();
        List<FoodMediaView> result = new ArrayList<>();
        for (FoodMediaView item : media) {
            if (item == null || item.url() == null) {
                continue;
            }
            String url = item.url().trim();
            String type = item.type() == null ? "image" : item.type().trim().toLowerCase();
            if (!MEDIA_TYPES.contains(type)) {
                throw new IllegalArgumentException("媒体类型只能是图片或视频");
            }
            if (url.isEmpty() || url.length() > MAX_URL || !seen.add(url)) {
                continue;
            }
            if (!url.startsWith("http://") && !url.startsWith("https://")) {
                throw new IllegalArgumentException("媒体地址需要以 http:// 或 https:// 开头");
            }
            result.add(new FoodMediaView(type, url));
        }
        return result;
    }

    private String writeMedia(List<FoodMediaView> media) {
        try {
            return objectMapper.writeValueAsString(media);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("媒体列表序列化失败", ex);
        }
    }

    private List<FoodMediaView> readMedia(String json) {
        if (json == null || json.isBlank()) {
            return List.of();
        }
        try {
            return objectMapper.readValue(json, new TypeReference<List<FoodMediaView>>() {
            });
        } catch (JsonProcessingException ex) {
            return List.of();
        }
    }

    private FoodSpotView toSpotView(FoodSpot spot) {
        return new FoodSpotView(spot.getId(), spot.getName(), nullToEmpty(spot.getAddress()),
                nullToEmpty(spot.getCity()), spot.getLatitude(), spot.getLongitude(),
                nullToEmpty(spot.getCategory()), spot.getPricePerPerson());
    }

    private String displayName(BlogUser user) {
        String nickname = trim(user.getNickname());
        return nickname.isEmpty() ? trim(user.getUsername()) : nickname;
    }

    private int safeInt(Integer value) {
        return value == null ? 0 : value;
    }

    private String nullToEmpty(String value) {
        return value == null ? "" : value;
    }

    private String trim(String value) {
        return value == null ? "" : value.trim();
    }
}
