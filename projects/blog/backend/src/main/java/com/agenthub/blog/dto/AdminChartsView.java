package com.agenthub.blog.dto;

import java.util.List;

/**
 * 数据概览可视化：近 7 日新增趋势、热门榜单与内容构成，
 * 供管理端概况页的图表组件直接渲染。
 */
public record AdminChartsView(
        List<DailyPoint> daily,
        List<RankArticle> topArticles,
        List<RankMusic> topMusic,
        List<RankFood> topFood,
        Composition composition) {

    /** 单日新增：date 为 yyyy-MM-dd */
    public record DailyPoint(
            String date,
            long articles,
            long musicTracks,
            long moments,
            long foodCheckins) {
    }

    public record RankArticle(
            String id,
            String slug,
            String title,
            long viewCount,
            long likeCount) {
    }

    public record RankMusic(
            String id,
            String title,
            String artist,
            long playCount,
            long likeCount) {
    }

    public record RankFood(
            String id,
            String spotName,
            String authorName,
            String verdict,
            long likeCount,
            long viewCount) {
    }

    /** 内容构成：各类型总量，用于环形图 */
    public record Composition(
            long moments,
            long comments,
            long barrages,
            long articles,
            long musicTracks,
            long playlists,
            long foodCheckins) {
    }
}
