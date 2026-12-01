package com.agenthub.blog.service;

import com.agenthub.blog.common.id.Ulid;
import com.agenthub.blog.dto.WallpaperEditionView;
import com.agenthub.blog.dto.WallpaperView;
import com.agenthub.blog.entity.Wallpaper;
import com.agenthub.blog.mapper.WallpaperMapper;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

/**
 * 站内背景管理。
 *
 * <p>背景按「场景」独立生效：首页、留言墙、动态、阅读页、音乐、关于、个人空间都可以各配一套；
 * 某场景没有单独配置时，公开接口自动回退到 global 全站默认。视频只作氛围背景，由前端强制静音。</p>
 *
 * <p>tone 决定画面色调：color 保留原图彩色，mono 走灰阶氛围。
 * edition 为「期数/栏目」，可把一批背景归入第一期/第二期，一键应用整期或一键回到原始版本。
 * 文件写入 MinIO，表中只存对象键。</p>
 */
@Service
public class WallpaperService {

    private static final int MAX_NAME = 80;
    private static final int MAX_EDITION = 40;
    private static final String GLOBAL = "global";
    private static final String COLOR = "color";
    private static final String DEFAULT_EDITION = "默认";

    private static final Set<String> SCENES = Set.of(
            GLOBAL, "home", "wall", "moments", "food", "reading", "music", "about", "space");
    private static final Set<String> TONES = Set.of(COLOR, "mono");
    private static final List<String> SCENE_ORDER = List.of(
            GLOBAL, "home", "wall", "moments", "food", "reading", "music", "about", "space");

    private final WallpaperMapper wallpaperMapper;
    private final MediaService mediaService;

    public WallpaperService(WallpaperMapper wallpaperMapper, MediaService mediaService) {
        this.wallpaperMapper = wallpaperMapper;
        this.mediaService = mediaService;
    }

    /** 取某场景当前生效的背景；该场景未配置时回退全站默认，仍未配置返回 null */
    public WallpaperView current(String scene) {
        String target = normalizeScene(scene);
        Wallpaper row = selectActive(target);
        if (row == null && !GLOBAL.equals(target)) {
            row = selectActive(GLOBAL);
        }
        return row == null ? null : view(row);
    }

    /** 全部风格，按期数 → 场景顺序 + 上传时间倒序，便于后台分组展示 */
    public List<WallpaperView> list() {
        return wallpaperMapper.selectList(null).stream()
                .sorted(Comparator
                        .comparing((Wallpaper w) -> safeEdition(w.getEdition()))
                        .thenComparingInt((Wallpaper w) -> sceneOrder(w.getScene()))
                        .thenComparing(Wallpaper::getCreatedAt,
                                Comparator.nullsLast(Comparator.reverseOrder())))
                .map(this::view)
                .toList();
    }

    /** 期数概览列表：按期数分组统计，最近创建的期排前面，「默认」始终置顶 */
    public List<WallpaperEditionView> editions() {
        Map<String, List<Wallpaper>> grouped = new LinkedHashMap<>();
        for (Wallpaper row : wallpaperMapper.selectList(null)) {
            grouped.computeIfAbsent(safeEdition(row.getEdition()), k -> new ArrayList<>()).add(row);
        }
        List<WallpaperEditionView> result = new ArrayList<>();
        for (Map.Entry<String, List<Wallpaper>> entry : grouped.entrySet()) {
            List<Wallpaper> rows = entry.getValue();
            Map<String, Integer> scenes = new LinkedHashMap<>();
            for (String scene : SCENE_ORDER) {
                long count = rows.stream().filter(w -> scene.equals(w.getScene())).count();
                if (count > 0) scenes.put(scene, (int) count);
            }
            long activeCount = rows.stream().filter(w -> w.getActive() != null && w.getActive() == 1).count();
            Wallpaper newest = rows.stream()
                    .max(Comparator.comparing(Wallpaper::getCreatedAt,
                            Comparator.nullsLast(Comparator.naturalOrder())))
                    .orElse(null);
            LocalDateTime first = rows.stream()
                    .map(Wallpaper::getCreatedAt)
                    .filter(Objects::nonNull)
                    .min(LocalDateTime::compareTo)
                    .orElse(null);
            String cover = newest != null
                    ? coverUrlOf(newest)
                    : "";
            result.add(new WallpaperEditionView(
                    entry.getKey(), rows.size(), (int) activeCount, scenes, cover, first));
        }
        result.sort(Comparator
                .comparing((WallpaperEditionView e) -> e.name())
                .reversed());
        result.sort(Comparator.comparingInt((WallpaperEditionView e) ->
                DEFAULT_EDITION.equals(e.name()) ? 0 : 1));
        return result;
    }

    /** 上传一套背景：文件落 MinIO、元信息落库；该场景还没有背景时自动启用 */
    @Transactional
    public WallpaperView upload(MultipartFile file, String name, MultipartFile cover,
                                String scene, String tone, String edition) {
        String targetScene = normalizeScene(scene);
        String targetTone = normalizeTone(tone);
        String targetEdition = safeEdition(edition);

        MediaService.StoredObject stored = mediaService.uploadWallpaper(file);
        String coverKey = "";
        try {
            if (cover != null && !cover.isEmpty()) {
                MediaService.StoredObject coverStored = mediaService.uploadCover(cover);
                coverKey = coverStored.key();
            }
        } catch (RuntimeException ex) {
            mediaService.remove(stored.key());
            throw ex;
        }

        long count = wallpaperMapper.selectCount(new LambdaQueryWrapper<Wallpaper>()
                .eq(Wallpaper::getScene, targetScene));
        Wallpaper row = new Wallpaper();
        row.setId(Ulid.generate());
        row.setName(safeName(name));
        row.setType(stored.contentType().startsWith("video/") ? "video" : "image");
        row.setScene(targetScene);
        row.setTone(targetTone);
        row.setEdition(targetEdition);
        row.setObjectKey(stored.key());
        row.setCoverKey(coverKey);
        row.setActive(count == 0 ? 1 : 0);
        row.setSizeBytes(stored.sizeBytes());
        row.setCreatedAt(LocalDateTime.now());
        row.setUpdatedAt(LocalDateTime.now());
        wallpaperMapper.insert(row);
        return view(row);
    }

    /** 启用某套背景：只清理它所属场景的旧生效项 */
    @Transactional
    public void activate(String id) {
        Wallpaper target = require(id);
        wallpaperMapper.update(null, new LambdaUpdateWrapper<Wallpaper>()
                .set(Wallpaper::getActive, 0)
                .eq(Wallpaper::getScene, target.getScene())
                .eq(Wallpaper::getActive, 1));
        wallpaperMapper.update(null, new LambdaUpdateWrapper<Wallpaper>()
                .set(Wallpaper::getActive, 1)
                .set(Wallpaper::getUpdatedAt, LocalDateTime.now())
                .eq(Wallpaper::getId, target.getId()));
    }

    /**
     * 一键应用整期：每个场景选用该期里最新上传的一套背景并激活；
     * 该期没有覆盖的场景清空生效项，自动回退到全站默认/本地默认。
     */
    @Transactional
    public int applyEdition(String rawEdition) {
        String targetEdition = safeEdition(rawEdition);
        List<Wallpaper> rows = wallpaperMapper.selectList(new LambdaQueryWrapper<Wallpaper>()
                .eq(Wallpaper::getEdition, targetEdition));

        // 先把所有场景的生效项清空，保证「整期切换」不残留上一期的内容
        wallpaperMapper.update(null, new LambdaUpdateWrapper<Wallpaper>()
                .set(Wallpaper::getActive, 0)
                .set(Wallpaper::getUpdatedAt, LocalDateTime.now())
                .eq(Wallpaper::getActive, 1));

        int applied = 0;
        for (String scene : SCENE_ORDER) {
            Wallpaper pick = rows.stream()
                    .filter(w -> scene.equals(w.getScene()))
                    .max(Comparator.comparing(Wallpaper::getCreatedAt,
                            Comparator.nullsLast(Comparator.naturalOrder())))
                    .orElse(null);
            if (pick == null) continue;
            wallpaperMapper.update(null, new LambdaUpdateWrapper<Wallpaper>()
                    .set(Wallpaper::getActive, 1)
                    .set(Wallpaper::getUpdatedAt, LocalDateTime.now())
                    .eq(Wallpaper::getId, pick.getId()));
            applied++;
        }
        return applied;
    }

    /** 一键回到原始版本：清空全部生效项，前端回退到站点内置壁纸 */
    @Transactional
    public void resetAll() {
        wallpaperMapper.update(null, new LambdaUpdateWrapper<Wallpaper>()
                .set(Wallpaper::getActive, 0)
                .set(Wallpaper::getUpdatedAt, LocalDateTime.now())
                .eq(Wallpaper::getActive, 1));
    }

    /** 给一批背景改期数名（重命名栏目） */
    @Transactional
    public void renameEdition(String rawFrom, String rawTo) {
        String from = safeEdition(rawFrom);
        String to = safeEdition(rawTo);
        if (from.equals(to)) return;
        wallpaperMapper.update(null, new LambdaUpdateWrapper<Wallpaper>()
                .set(Wallpaper::getEdition, to)
                .set(Wallpaper::getUpdatedAt, LocalDateTime.now())
                .eq(Wallpaper::getEdition, from));
    }

    /** 删除一期：连同该期所有背景文件一起清理 */
    @Transactional
    public void deleteEdition(String rawEdition) {
        String target = safeEdition(rawEdition);
        List<Wallpaper> rows = wallpaperMapper.selectList(new LambdaQueryWrapper<Wallpaper>()
                .eq(Wallpaper::getEdition, target));
        for (Wallpaper row : rows) {
            mediaService.remove(row.getObjectKey());
            if (row.getCoverKey() != null && !row.getCoverKey().isBlank()) {
                mediaService.remove(row.getCoverKey());
            }
        }
        wallpaperMapper.delete(new LambdaQueryWrapper<Wallpaper>()
                .eq(Wallpaper::getEdition, target));
    }

    /** 清空某场景的独立配置，让页面回退到全站默认背景 */
    @Transactional
    public void resetScene(String scene) {
        String target = normalizeScene(scene);
        wallpaperMapper.update(null, new LambdaUpdateWrapper<Wallpaper>()
                .set(Wallpaper::getActive, 0)
                .set(Wallpaper::getUpdatedAt, LocalDateTime.now())
                .eq(Wallpaper::getScene, target)
                .eq(Wallpaper::getActive, 1));
    }

    /** 重命名风格 */
    public void rename(String id, String name) {
        Wallpaper target = require(id);
        wallpaperMapper.update(null, new LambdaUpdateWrapper<Wallpaper>()
                .set(Wallpaper::getName, safeName(name))
                .set(Wallpaper::getUpdatedAt, LocalDateTime.now())
                .eq(Wallpaper::getId, target.getId()));
    }

    /** 删除背景；若删的是该场景生效项，自动启用同场景剩余最新的一套 */
    @Transactional
    public void delete(String id) {
        Wallpaper target = require(id);
        String scene = normalizeScene(target.getScene());
        boolean wasActive = target.getActive() != null && target.getActive() == 1;
        wallpaperMapper.deleteById(id);
        mediaService.remove(target.getObjectKey());
        if (target.getCoverKey() != null && !target.getCoverKey().isBlank()) {
            mediaService.remove(target.getCoverKey());
        }
        if (wasActive) {
            Wallpaper next = wallpaperMapper.selectOne(new LambdaQueryWrapper<Wallpaper>()
                    .eq(Wallpaper::getScene, scene)
                    .orderByDesc(Wallpaper::getCreatedAt)
                    .last("limit 1"));
            if (next != null) {
                wallpaperMapper.update(null, new LambdaUpdateWrapper<Wallpaper>()
                        .set(Wallpaper::getActive, 1)
                        .eq(Wallpaper::getId, next.getId()));
            }
        }
    }

    private Wallpaper selectActive(String scene) {
        return wallpaperMapper.selectOne(new LambdaQueryWrapper<Wallpaper>()
                .eq(Wallpaper::getScene, scene)
                .eq(Wallpaper::getActive, 1)
                .last("limit 1"));
    }

    private Wallpaper require(String id) {
        Wallpaper row = wallpaperMapper.selectById(id);
        if (row == null) {
            throw new IllegalArgumentException("背景不存在");
        }
        return row;
    }

    private String normalizeScene(String raw) {
        String value = raw == null ? "" : raw.trim();
        if (value.isEmpty()) {
            return GLOBAL;
        }
        if (!SCENES.contains(value)) {
            throw new IllegalArgumentException("未知的背景场景：" + value);
        }
        return value;
    }

    private String normalizeTone(String raw) {
        String value = raw == null ? "" : raw.trim();
        if (value.isEmpty()) {
            return COLOR;
        }
        if (!TONES.contains(value)) {
            throw new IllegalArgumentException("未知的色调类型：" + value);
        }
        return value;
    }

    private String safeEdition(String raw) {
        String value = raw == null ? "" : raw.trim();
        if (value.isEmpty()) return DEFAULT_EDITION;
        return value.length() > MAX_EDITION ? value.substring(0, MAX_EDITION) : value;
    }

    private int sceneOrder(String scene) {
        int index = SCENE_ORDER.indexOf(scene);
        return index < 0 ? SCENE_ORDER.size() : index;
    }

    private String safeName(String name) {
        String value = name == null ? "" : name.trim();
        return value.length() > MAX_NAME ? value.substring(0, MAX_NAME) : value;
    }

    private String coverUrlOf(Wallpaper row) {
        String cover = row.getCoverKey();
        return cover == null || cover.isBlank()
                ? mediaService.urlFor(row.getObjectKey())
                : mediaService.urlFor(cover);
    }

    private WallpaperView view(Wallpaper row) {
        String cover = row.getCoverKey() == null || row.getCoverKey().isBlank()
                ? "" : mediaService.urlFor(row.getCoverKey());
        return new WallpaperView(
                row.getId(),
                row.getName() == null ? "" : row.getName(),
                row.getType(),
                normalizeScene(row.getScene()),
                normalizeTone(row.getTone()),
                safeEdition(row.getEdition()),
                mediaService.urlFor(row.getObjectKey()),
                cover,
                row.getActive() != null && row.getActive() == 1,
                row.getSizeBytes() == null ? 0 : row.getSizeBytes(),
                row.getCreatedAt());
    }
}
