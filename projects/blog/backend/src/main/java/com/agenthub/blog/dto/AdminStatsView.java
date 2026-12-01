package com.agenthub.blog.dto;

/**
 * 数据概览：全平台总量 + 待审数（文章 / 曲目）与三个隐藏数（status=0），
 * 概览卡片可联动跳转对应模块的筛选。
 */
public record AdminStatsView(
        long moments,
        long comments,
        long barrages,
        long likes,
        long checkins,
        long musicTracks,
        long follows,
        long articles,
        long playlists,
        long foodCheckins,
        long pendingArticles,
        long pendingMusic,
        long hiddenMoments,
        long hiddenComments,
        long hiddenBarrages
) {
}
