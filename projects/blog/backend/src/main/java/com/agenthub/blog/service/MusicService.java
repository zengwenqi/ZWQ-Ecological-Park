package com.agenthub.blog.service;

import com.agenthub.blog.common.id.Ulid;
import com.agenthub.blog.dto.MusicTrackView;
import com.agenthub.blog.entity.MusicTrack;
import com.agenthub.blog.mapper.MusicTrackMapper;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Set;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

/**
 * 曲库管理：音频与封面写入 MinIO，元信息落库。
 *
 * <p>status=1 表示已发布，status=0 表示待审核；公开接口只返回已发布曲目，
 * 管理端可查看全部并按需审核。用户编辑自己的曲目后回到待审核状态，由管理员复核。</p>
 */
@Service
public class MusicService {

    public static final int STATUS_PENDING = 0;
    public static final int STATUS_PUBLISHED = 1;

    private static final int MAX_TITLE = 64;
    private static final int MAX_ARTIST = 64;
    private static final int MAX_TRACKS = 200;

    /** 广场栏目分类，管理端与用户上传共用 */
    public static final Set<String> CATEGORIES = Set.of(
            "chinese", "japanese", "korean", "western", "anime", "pure", "other");

    private final MusicTrackMapper trackMapper;
    private final MediaService mediaService;

    public MusicService(MusicTrackMapper trackMapper, MediaService mediaService) {
        this.trackMapper = trackMapper;
        this.mediaService = mediaService;
    }

    /** 公开曲库：只返回已发布曲目；category 为空返回全部 */
    public List<MusicTrackView> list(String category) {
        return list(STATUS_PUBLISHED, category);
    }

    /** 管理端曲库：status 为空时返回全部 */
    public List<MusicTrackView> list(Integer status, String category) {
        String safeCategory = normalizeCategory(category);
        return trackMapper.selectList(new LambdaQueryWrapper<MusicTrack>()
                        .eq(status != null, MusicTrack::getStatus, status)
                        .eq(safeCategory != null, MusicTrack::getCategory, safeCategory)
                        .orderByAsc(MusicTrack::getCreatedAt)
                        .last("LIMIT " + MAX_TRACKS))
                .stream()
                .map(this::view)
                .toList();
    }

    /** 我的上传：包含待审与已下架，供个人中心查看进度 */
    public List<MusicTrackView> listByOwner(Long ownerId) {
        return trackMapper.selectList(new LambdaQueryWrapper<MusicTrack>()
                        .eq(MusicTrack::getOwnerUserId, ownerId)
                        .orderByDesc(MusicTrack::getCreatedAt)
                        .last("LIMIT " + MAX_TRACKS))
                .stream()
                .map(this::view)
                .toList();
    }

    /** 管理端上传：封面必填，上传即发布 */
    public MusicTrackView add(MultipartFile file, MultipartFile cover, String title, String artist, String category) {
        return add(file, cover, title, artist, category, null, STATUS_PUBLISHED);
    }

    /** 通用上传：普通用户上传时 ownerUserId 为本人、status=0 待审核 */
    public MusicTrackView add(MultipartFile file, MultipartFile cover, String title, String artist, String category,
                              Long ownerUserId, int status) {
        String safeTitle = requireTitle(title);
        String safeArtist = normalizeArtist(artist);
        String safeCategory = requireCategory(category);

        MediaService.StoredObject stored = mediaService.uploadAudio(file);
        MediaService.StoredObject storedCover;
        try {
            storedCover = mediaService.uploadCover(cover);
        } catch (RuntimeException ex) {
            mediaService.remove(stored.key());
            throw ex;
        }

        LocalDateTime now = LocalDateTime.now();
        MusicTrack track = new MusicTrack();
        track.setId(Ulid.generate());
        track.setTitle(safeTitle);
        track.setArtist(safeArtist);
        track.setCategory(safeCategory);
        track.setObjectKey(stored.key());
        track.setCoverKey(storedCover.key());
        track.setOwnerUserId(ownerUserId);
        track.setStatus(status);
        track.setReviewNote("");
        track.setContentType(stored.contentType());
        track.setSizeBytes(stored.sizeBytes());
        track.setPlayCount(0L);
        track.setLikeCount(0L);
        track.setCreatedAt(now);
        track.setUpdatedAt(now);
        try {
            trackMapper.insert(track);
        } catch (RuntimeException ex) {
            // 落库失败时回收刚写入的音频与封面，避免产生孤儿对象
            mediaService.remove(stored.key());
            mediaService.remove(storedCover.key());
            throw ex;
        }
        return view(track);
    }

    /**
     * 用户编辑自己上传的曲目：曲名/艺人/分类/封面可改，音频本体不可替换。
     *
     * <p>编辑后曲目回到待审核状态，由管理员重新复核；旧封面在替换成功后回收。</p>
     */
    public MusicTrackView editMine(String id, Long ownerId, String title, String artist, String category,
                                   MultipartFile cover) {
        MusicTrack track = trackMapper.selectById(id);
        if (track == null) {
            throw new IllegalArgumentException("曲目不存在");
        }
        if (!ownerId.equals(track.getOwnerUserId())) {
            throw new IllegalArgumentException("只能编辑自己上传的曲目");
        }

        String safeTitle = requireTitle(title);
        String safeArtist = normalizeArtist(artist);
        String safeCategory = requireCategory(category);

        String oldCoverKey = track.getCoverKey();
        String newCoverKey = oldCoverKey;
        if (cover != null && !cover.isEmpty()) {
            MediaService.StoredObject storedCover = mediaService.uploadCover(cover);
            newCoverKey = storedCover.key();
        }

        trackMapper.update(null, new LambdaUpdateWrapper<MusicTrack>()
                .eq(MusicTrack::getId, id)
                .set(MusicTrack::getTitle, safeTitle)
                .set(MusicTrack::getArtist, safeArtist)
                .set(MusicTrack::getCategory, safeCategory)
                .set(MusicTrack::getCoverKey, newCoverKey)
                .set(MusicTrack::getStatus, STATUS_PENDING)
                .set(MusicTrack::getReviewNote, "")
                .set(MusicTrack::getUpdatedAt, LocalDateTime.now()));

        // 替换成功后回收旧封面（换封面且旧封面存在时）
        if (!newCoverKey.equals(oldCoverKey) && oldCoverKey != null && !oldCoverKey.isBlank()) {
            mediaService.remove(oldCoverKey);
        }

        MusicTrack updated = trackMapper.selectById(id);
        return view(updated == null ? track : updated);
    }

    /** 审核曲目：0 待审 / 1 通过 / 2 驳回 / 3 下架 */
    public void review(String id, int status, String note) {
        if (status < 0 || status > 3) {
            throw new IllegalArgumentException("状态只能是 0（待审）、1（通过）、2（驳回）或 3（下架）");
        }
        MusicTrack track = trackMapper.selectById(id);
        if (track == null) {
            throw new IllegalArgumentException("曲目不存在");
        }
        String safeNote = note == null ? "" : note.trim();
        if (safeNote.length() > 255) {
            safeNote = safeNote.substring(0, 255);
        }
        trackMapper.update(null, new LambdaUpdateWrapper<MusicTrack>()
                .eq(MusicTrack::getId, id)
                .set(MusicTrack::getStatus, status)
                .set(MusicTrack::getReviewNote, safeNote)
                .set(MusicTrack::getUpdatedAt, LocalDateTime.now()));
    }

    public void delete(String id) {
        MusicTrack track = trackMapper.selectById(id);
        if (track == null) {
            throw new IllegalArgumentException("曲目不存在");
        }
        trackMapper.deleteById(id);
        mediaService.remove(track.getObjectKey());
        if (track.getCoverKey() != null && !track.getCoverKey().isBlank()) {
            mediaService.remove(track.getCoverKey());
        }
    }

    public MusicTrackView view(MusicTrack track) {
        String coverKey = track.getCoverKey();
        return new MusicTrackView(
                track.getId(),
                track.getTitle(),
                track.getArtist(),
                track.getCategory() == null ? "other" : track.getCategory(),
                mediaService.urlFor(track.getObjectKey()),
                coverKey == null || coverKey.isBlank() ? "" : mediaService.urlFor(coverKey),
                track.getSizeBytes() == null ? 0 : track.getSizeBytes(),
                track.getPlayCount() == null ? 0 : track.getPlayCount(),
                track.getLikeCount() == null ? 0 : track.getLikeCount(),
                track.getStatus() == null ? STATUS_PUBLISHED : track.getStatus(),
                track.getOwnerUserId(),
                track.getReviewNote() == null ? "" : track.getReviewNote(),
                track.getCreatedAt());
    }

    /**
     * 播放上报：前端起播时调用一次，播放量 +1。
     * 公开接口，仅校验曲目存在且处于发布状态；防刷由前端按会话去重。
     */
    public void reportPlay(String id) {
        MusicTrack track = trackMapper.selectById(id);
        if (track == null || track.getStatus() == null || track.getStatus() != STATUS_PUBLISHED) {
            return;
        }
        try {
            trackMapper.update(null, new LambdaUpdateWrapper<MusicTrack>()
                    .eq(MusicTrack::getId, id)
                    .setSql("play_count = play_count + 1"));
        } catch (RuntimeException ignored) {
            // 播放计数失败不影响播放
        }
    }

    /** 曲目红心数 ±delta（liked 歌单增删时同步），0 下限保护 */
    public void bumpLikeCount(String id, int delta) {
        try {
            trackMapper.update(null, new LambdaUpdateWrapper<MusicTrack>()
                    .eq(MusicTrack::getId, id)
                    .setSql("like_count = GREATEST(like_count + (" + delta + "), 0)"));
        } catch (RuntimeException ignored) {
            // 冗余列同步失败不影响红心明细
        }
    }

    /** 非法分类归入 other，空值返回 null 表示不过滤 */
    private String normalizeCategory(String category) {
        if (category == null || category.isBlank() || "all".equalsIgnoreCase(category)) {
            return null;
        }
        String value = category.trim().toLowerCase();
        return CATEGORIES.contains(value) ? value : "other";
    }

    /** 写库用分类：空值兜底 other，保证 NOT NULL 列有值 */
    private String requireCategory(String category) {
        String normalized = normalizeCategory(category);
        return normalized == null ? "other" : normalized;
    }

    private String requireTitle(String title) {
        String safeTitle = title == null ? "" : title.trim();
        if (safeTitle.isEmpty()) {
            throw new IllegalArgumentException("请填写曲名");
        }
        if (safeTitle.length() > MAX_TITLE) {
            throw new IllegalArgumentException("曲名不能超过 " + MAX_TITLE + " 个字");
        }
        return safeTitle;
    }

    private String normalizeArtist(String artist) {
        String safeArtist = artist == null ? "" : artist.trim();
        if (safeArtist.isEmpty()) {
            safeArtist = "未知";
        }
        if (safeArtist.length() > MAX_ARTIST) {
            throw new IllegalArgumentException("艺人名不能超过 " + MAX_ARTIST + " 个字");
        }
        return safeArtist;
    }
}
