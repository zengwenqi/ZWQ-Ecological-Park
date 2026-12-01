package com.agenthub.blog.dto;

/**
 * 个人主页的计数摘要：只统计公开可见的内容，口径与列表页一致。
 */
public record ProfileStats(
        long articles,
        long moments,
        long checkins,
        long spots,
        long tracks,
        long followers) {
}
