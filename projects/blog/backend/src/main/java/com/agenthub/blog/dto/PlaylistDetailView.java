package com.agenthub.blog.dto;

import java.util.List;

/**
 * 歌单详情：概要 + 按 position 排序的曲目。
 */
public record PlaylistDetailView(
        PlaylistView playlist,
        List<MusicTrackView> tracks) {
}
