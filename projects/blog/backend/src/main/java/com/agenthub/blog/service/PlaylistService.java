package com.agenthub.blog.service;

import com.agenthub.blog.common.id.Ulid;
import com.agenthub.blog.dto.AdminPlaylistRow;
import com.agenthub.blog.dto.MusicTrackView;
import com.agenthub.blog.dto.PlaylistDetailView;
import com.agenthub.blog.dto.PlaylistRequest;
import com.agenthub.blog.dto.PlaylistView;
import com.agenthub.blog.entity.BlogUser;
import com.agenthub.blog.entity.MusicTrack;
import com.agenthub.blog.entity.Playlist;
import com.agenthub.blog.entity.PlaylistTrack;
import com.agenthub.blog.mapper.BlogUserMapper;
import com.agenthub.blog.mapper.MusicTrackMapper;
import com.agenthub.blog.mapper.PlaylistMapper;
import com.agenthub.blog.mapper.PlaylistTrackMapper;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 歌单体系：system（站长公开默认歌单）、liked（我喜欢的音乐，每用户一条）、
 * custom（自建歌单，可多个）。访客只能读取 system 公开歌单。
 */
@Service
public class PlaylistService {

    public static final String KIND_SYSTEM = "system";
    public static final String KIND_LIKED = "liked";
    public static final String KIND_CUSTOM = "custom";
    public static final long SYSTEM_OWNER = 0L;

    private static final int MAX_NAME = 80;
    private static final int MAX_DESC = 255;
    private static final int MAX_CUSTOM = 50;
    private static final int MAX_TRACKS = 500;

    private final PlaylistMapper playlistMapper;
    private final PlaylistTrackMapper linkMapper;
    private final MusicTrackMapper trackMapper;
    private final MusicService musicService;
    private final BlogUserMapper blogUserMapper;

    public PlaylistService(PlaylistMapper playlistMapper,
                           PlaylistTrackMapper linkMapper,
                           MusicTrackMapper trackMapper,
                           MusicService musicService,
                           BlogUserMapper blogUserMapper) {
        this.playlistMapper = playlistMapper;
        this.linkMapper = linkMapper;
        this.trackMapper = trackMapper;
        this.musicService = musicService;
        this.blogUserMapper = blogUserMapper;
    }

    /** 公开歌单：仅 system 且 visibility=1，访客默认入口 */
    public List<PlaylistView> publicPlaylists() {
        return playlistMapper.selectList(new LambdaQueryWrapper<Playlist>()
                        .eq(Playlist::getKind, KIND_SYSTEM)
                        .eq(Playlist::getVisibility, 1)
                        .orderByAsc(Playlist::getSort)
                        .orderByAsc(Playlist::getCreatedAt))
                .stream()
                .map(row -> view(row, null))
                .toList();
    }

    /** 歌单详情：公开歌单任何人可读，私有歌单仅归属者可读 */
    public PlaylistDetailView detail(String id, Long viewerId) {
        Playlist playlist = require(id);
        boolean owned = viewerId != null && viewerId.equals(playlist.getOwnerUserId());
        // 公开歌单可凭链接分享；访客首页仍然只展示系统默认歌单
        boolean isPublic = playlist.getVisibility() != null && playlist.getVisibility() == 1;
        if (!owned && !isPublic) {
            throw new IllegalArgumentException("歌单不存在或无权访问");
        }
        return new PlaylistDetailView(view(playlist, viewerId), orderedTracks(id));
    }

    /** 我的歌单：我喜欢的音乐 + 自建歌单 */
    public List<PlaylistView> mine(Long userId) {
        List<PlaylistView> result = new ArrayList<>();
        result.add(view(ensureLiked(userId), userId));
        playlistMapper.selectList(new LambdaQueryWrapper<Playlist>()
                        .eq(Playlist::getOwnerUserId, userId)
                        .eq(Playlist::getKind, KIND_CUSTOM)
                        .orderByDesc(Playlist::getUpdatedAt))
                .forEach(row -> result.add(view(row, userId)));
        return result;
    }

    public PlaylistView create(Long userId, PlaylistRequest request) {
        String name = requireName(request == null ? null : request.name());
        String description = safeDescription(request == null ? null : request.description());
        long customCount = playlistMapper.selectCount(new LambdaQueryWrapper<Playlist>()
                .eq(Playlist::getOwnerUserId, userId)
                .eq(Playlist::getKind, KIND_CUSTOM));
        if (customCount >= MAX_CUSTOM) {
            throw new IllegalArgumentException("自建歌单最多 " + MAX_CUSTOM + " 个");
        }
        LocalDateTime now = LocalDateTime.now();
        Playlist playlist = new Playlist();
        playlist.setId(Ulid.generate());
        playlist.setOwnerUserId(userId);
        playlist.setKind(KIND_CUSTOM);
        playlist.setName(name);
        playlist.setDescription(description);
        playlist.setCoverUrl("");
        playlist.setVisibility(request != null && Boolean.TRUE.equals(request.visibility()) ? 1 : 0);
        playlist.setSort(0);
        playlist.setCreatedAt(now);
        playlist.setUpdatedAt(now);
        playlistMapper.insert(playlist);
        return view(playlist, userId);
    }

    public PlaylistView update(Long userId, String id, PlaylistRequest request) {
        Playlist playlist = requireOwnedCustom(userId, id);
        String name = request == null ? null : request.name();
        String description = request == null ? null : request.description();
        Boolean visibility = request == null ? null : request.visibility();
        LambdaUpdateWrapper<Playlist> update = new LambdaUpdateWrapper<Playlist>()
                .eq(Playlist::getId, playlist.getId())
                .set(Playlist::getUpdatedAt, LocalDateTime.now());
        if (name != null) {
            update.set(Playlist::getName, requireName(name));
        }
        if (description != null) {
            update.set(Playlist::getDescription, safeDescription(description));
        }
        if (visibility != null) {
            update.set(Playlist::getVisibility, visibility ? 1 : 0);
        }
        playlistMapper.update(null, update);
        return view(require(id), userId);
    }

    @Transactional
    public void delete(Long userId, String id) {
        Playlist playlist = requireOwnedCustom(userId, id);
        linkMapper.delete(new LambdaQueryWrapper<PlaylistTrack>()
                .eq(PlaylistTrack::getPlaylistId, playlist.getId()));
        playlistMapper.deleteById(playlist.getId());
    }

    /** 加曲：只能操作自己的 liked / custom 歌单，且曲目必须已发布 */
    public PlaylistView addTrack(Long userId, String playlistId, String trackId) {
        Playlist playlist = requireOwned(userId, playlistId);
        if (KIND_SYSTEM.equals(playlist.getKind())) {
            throw new IllegalArgumentException("默认歌单由站长维护");
        }
        appendTrack(playlistId, trackId);
        return view(require(playlistId), userId);
    }

    public PlaylistView removeTrack(Long userId, String playlistId, String trackId) {
        Playlist playlist = requireOwned(userId, playlistId);
        if (KIND_SYSTEM.equals(playlist.getKind())) {
            throw new IllegalArgumentException("默认歌单由站长维护");
        }
        dropTrack(playlistId, trackId);
        return view(require(playlistId), userId);
    }

    /** 站长：默认歌单加曲 */
    public PlaylistView adminAddTrack(String playlistId, String trackId) {
        Playlist playlist = require(playlistId);
        appendTrack(playlist.getId(), trackId);
        return view(playlist, null);
    }

    /** 站长：默认歌单移除曲目 */
    public PlaylistView adminRemoveTrack(String playlistId, String trackId) {
        Playlist playlist = require(playlistId);
        dropTrack(playlist.getId(), trackId);
        return view(playlist, null);
    }

    /** 站长：全量歌单（不含每用户的「我喜欢的音乐」） */
    public List<AdminPlaylistRow> adminList() {
        List<Playlist> rows = playlistMapper.selectList(new LambdaQueryWrapper<Playlist>()
                .ne(Playlist::getKind, KIND_LIKED)
                .orderByAsc(Playlist::getKind)
                .orderByDesc(Playlist::getUpdatedAt));
        List<Long> ownerIds = rows.stream()
                .map(Playlist::getOwnerUserId)
                .filter(id -> id != null && id > 0)
                .distinct()
                .toList();
        Map<Long, String> names = new LinkedHashMap<>();
        if (!ownerIds.isEmpty()) {
            for (BlogUser user : blogUserMapper.selectBatchIds(ownerIds)) {
                names.put(user.getId(), user.getNickname() == null || user.getNickname().isBlank()
                        ? user.getUsername() : user.getNickname());
            }
        }
        return rows.stream()
                .map(row -> new AdminPlaylistRow(
                        row.getId(),
                        row.getName(),
                        row.getKind(),
                        row.getDescription(),
                        row.getVisibility() == null ? 0 : row.getVisibility(),
                        row.getOwnerUserId() == null ? 0 : row.getOwnerUserId(),
                        names.getOrDefault(row.getOwnerUserId(), row.getOwnerUserId() != null && row.getOwnerUserId() == 0
                                ? "站长" : ""),
                        linkMapper.selectCount(new LambdaQueryWrapper<PlaylistTrack>()
                                .eq(PlaylistTrack::getPlaylistId, row.getId())),
                        row.getCreatedAt()))
                .toList();
    }

    /** 站长：查看任意歌单详情与曲目，不受归属限制 */
    public PlaylistDetailView adminDetail(String id) {
        return new PlaylistDetailView(view(require(id), null), orderedTracks(id));
    }

    /** 站长：新建公开歌单 */
    public PlaylistView adminCreate(PlaylistRequest request) {
        String name = requireName(request == null ? null : request.name());
        String description = safeDescription(request == null ? null : request.description());
        boolean visible = request == null || request.visibility() == null || request.visibility();
        LocalDateTime now = LocalDateTime.now();
        Playlist playlist = new Playlist();
        playlist.setId(Ulid.generate());
        playlist.setOwnerUserId(SYSTEM_OWNER);
        playlist.setKind(KIND_SYSTEM);
        playlist.setName(name);
        playlist.setDescription(description);
        playlist.setCoverUrl("");
        playlist.setVisibility(visible ? 1 : 0);
        playlist.setSort((int) playlistMapper.selectCount(new LambdaQueryWrapper<Playlist>()
                .eq(Playlist::getKind, KIND_SYSTEM)).longValue());
        playlist.setCreatedAt(now);
        playlist.setUpdatedAt(now);
        playlistMapper.insert(playlist);
        return view(playlist, null);
    }

    /** 站长：编辑任意歌单（「我喜欢的音乐」除外） */
    public PlaylistView adminUpdate(String id, PlaylistRequest request) {
        Playlist playlist = require(id);
        if (KIND_LIKED.equals(playlist.getKind())) {
            throw new IllegalArgumentException("用户偏好歌单不可在后台修改");
        }
        LambdaUpdateWrapper<Playlist> update = new LambdaUpdateWrapper<Playlist>()
                .eq(Playlist::getId, id)
                .set(Playlist::getUpdatedAt, LocalDateTime.now());
        if (request != null && request.name() != null) {
            update.set(Playlist::getName, requireName(request.name()));
        }
        if (request != null && request.description() != null) {
            update.set(Playlist::getDescription, safeDescription(request.description()));
        }
        if (request != null && request.visibility() != null) {
            update.set(Playlist::getVisibility, request.visibility() ? 1 : 0);
        }
        playlistMapper.update(null, update);
        return view(require(id), null);
    }

    @Transactional
    public void adminDelete(String id) {
        Playlist playlist = require(id);
        if (KIND_LIKED.equals(playlist.getKind())) {
            throw new IllegalArgumentException("用户偏好歌单不可删除");
        }
        linkMapper.delete(new LambdaQueryWrapper<PlaylistTrack>()
                .eq(PlaylistTrack::getPlaylistId, id));
        playlistMapper.deleteById(id);
    }

    /** 站长：根据曲目名搜索可加入歌单的已发布曲目 */
    public List<MusicTrackView> publishedTracks() {
        return musicService.list((String) null);
    }

    /** 把曲目追加到歌单末尾，重复添加直接忽略 */
    private void appendTrack(String playlistId, String trackId) {
        if (trackId == null || trackId.isBlank()) {
            throw new IllegalArgumentException("请选择曲目");
        }
        MusicTrack track = trackMapper.selectById(trackId);
        if (track == null || track.getStatus() == null || track.getStatus() != MusicService.STATUS_PUBLISHED) {
            throw new IllegalArgumentException("曲目不存在或尚未通过审核");
        }
        boolean exists = linkMapper.selectCount(new LambdaQueryWrapper<PlaylistTrack>()
                .eq(PlaylistTrack::getPlaylistId, playlistId)
                .eq(PlaylistTrack::getTrackId, trackId)) > 0;
        if (exists) {
            return;
        }
        PlaylistTrack last = linkMapper.selectOne(new LambdaQueryWrapper<PlaylistTrack>()
                .eq(PlaylistTrack::getPlaylistId, playlistId)
                .orderByDesc(PlaylistTrack::getPosition)
                .last("LIMIT 1"));
        int next = last == null || last.getPosition() == null ? 0 : last.getPosition() + 1;
        PlaylistTrack link = new PlaylistTrack();
        link.setId(Ulid.generate());
        link.setPlaylistId(playlistId);
        link.setTrackId(trackId);
        link.setPosition(next);
        link.setCreatedAt(LocalDateTime.now());
        linkMapper.insert(link);
        touch(playlistId);
    }

    private void dropTrack(String playlistId, String trackId) {
        linkMapper.delete(new LambdaQueryWrapper<PlaylistTrack>()
                .eq(PlaylistTrack::getPlaylistId, playlistId)
                .eq(PlaylistTrack::getTrackId, trackId));
        touch(playlistId);
    }

    /** 喜欢 = 加入「我喜欢的音乐」 */
    public void like(Long userId, String trackId) {
        boolean already = liked(userId, trackId);
        addTrack(userId, ensureLiked(userId).getId(), trackId);
        if (!already) {
            musicService.bumpLikeCount(trackId, 1);
        }
    }

    public void unlike(Long userId, String trackId) {
        String likedId = ensureLiked(userId).getId();
        int removed = linkMapper.delete(new LambdaQueryWrapper<PlaylistTrack>()
                .eq(PlaylistTrack::getPlaylistId, likedId)
                .eq(PlaylistTrack::getTrackId, trackId));
        touch(likedId);
        if (removed > 0) {
            musicService.bumpLikeCount(trackId, -1);
        }
    }

    /** 当前用户已喜欢的曲目 ID，供列表页渲染红心状态 */
    public Set<String> likedIds(Long userId) {
        String likedId = ensureLiked(userId).getId();
        return linkMapper.selectList(new LambdaQueryWrapper<PlaylistTrack>()
                        .eq(PlaylistTrack::getPlaylistId, likedId))
                .stream()
                .map(PlaylistTrack::getTrackId)
                .collect(Collectors.toSet());
    }

    public boolean liked(Long userId, String trackId) {
        return likedIds(userId).contains(trackId);
    }

    /** 「我喜欢的音乐」随用户首次访问自动创建 */
    public Playlist ensureLiked(Long userId) {
        Playlist liked = playlistMapper.selectOne(new LambdaQueryWrapper<Playlist>()
                .eq(Playlist::getOwnerUserId, userId)
                .eq(Playlist::getKind, KIND_LIKED)
                .last("LIMIT 1"));
        if (liked != null) {
            return liked;
        }
        LocalDateTime now = LocalDateTime.now();
        Playlist playlist = new Playlist();
        playlist.setId(Ulid.generate());
        playlist.setOwnerUserId(userId);
        playlist.setKind(KIND_LIKED);
        playlist.setName("我喜欢的音乐");
        playlist.setDescription("点亮的红心都会收进这里");
        playlist.setCoverUrl("");
        playlist.setVisibility(0);
        playlist.setSort(0);
        playlist.setCreatedAt(now);
        playlist.setUpdatedAt(now);
        playlistMapper.insert(playlist);
        return playlist;
    }

    private List<MusicTrackView> orderedTracks(String playlistId) {
        List<PlaylistTrack> links = linkMapper.selectList(new LambdaQueryWrapper<PlaylistTrack>()
                .eq(PlaylistTrack::getPlaylistId, playlistId)
                .orderByAsc(PlaylistTrack::getPosition)
                .orderByAsc(PlaylistTrack::getCreatedAt)
                .last("LIMIT " + MAX_TRACKS));
        if (links.isEmpty()) {
            return List.of();
        }
        List<String> ids = links.stream().map(PlaylistTrack::getTrackId).toList();
        Map<String, MusicTrack> found = new LinkedHashMap<>();
        for (MusicTrack track : trackMapper.selectBatchIds(ids)) {
            found.put(track.getId(), track);
        }
        List<MusicTrackView> result = new ArrayList<>();
        for (String id : ids) {
            MusicTrack track = found.get(id);
            // 已下架或删除的曲目不再出现在歌单里
            if (track != null && track.getStatus() != null && track.getStatus() == MusicService.STATUS_PUBLISHED) {
                result.add(musicService.view(track));
            }
        }
        return result;
    }

    private PlaylistView view(Playlist playlist, Long viewerId) {
        long count = linkMapper.selectCount(new LambdaQueryWrapper<PlaylistTrack>()
                .eq(PlaylistTrack::getPlaylistId, playlist.getId()));
        boolean editable = viewerId != null
                && viewerId.equals(playlist.getOwnerUserId())
                && KIND_CUSTOM.equals(playlist.getKind());
        return new PlaylistView(
                playlist.getId(),
                playlist.getName(),
                playlist.getDescription(),
                playlist.getCoverUrl(),
                playlist.getKind(),
                playlist.getVisibility() == null ? 0 : playlist.getVisibility(),
                count,
                editable,
                playlist.getOwnerUserId(),
                playlist.getCreatedAt(),
                playlist.getUpdatedAt());
    }

    private Playlist require(String id) {
        Playlist playlist = id == null ? null : playlistMapper.selectById(id);
        if (playlist == null) {
            throw new IllegalArgumentException("歌单不存在");
        }
        return playlist;
    }

    private Playlist requireOwned(Long userId, String id) {
        Playlist playlist = require(id);
        if (!userId.equals(playlist.getOwnerUserId())) {
            throw new IllegalArgumentException("歌单不存在或无权操作");
        }
        return playlist;
    }

    private Playlist requireOwnedCustom(Long userId, String id) {
        Playlist playlist = requireOwned(userId, id);
        if (!KIND_CUSTOM.equals(playlist.getKind())) {
            throw new IllegalArgumentException("系统歌单不可修改");
        }
        return playlist;
    }

    private void touch(String playlistId) {
        playlistMapper.update(null, new LambdaUpdateWrapper<Playlist>()
                .eq(Playlist::getId, playlistId)
                .set(Playlist::getUpdatedAt, LocalDateTime.now()));
    }

    private String requireName(String raw) {
        String name = raw == null ? "" : raw.trim();
        if (name.isEmpty()) {
            throw new IllegalArgumentException("请填写歌单名");
        }
        if (name.length() > MAX_NAME) {
            throw new IllegalArgumentException("歌单名不能超过 " + MAX_NAME + " 个字");
        }
        return name;
    }

    private String safeDescription(String raw) {
        String description = raw == null ? "" : raw.trim();
        return description.length() > MAX_DESC ? description.substring(0, MAX_DESC) : description;
    }
}
