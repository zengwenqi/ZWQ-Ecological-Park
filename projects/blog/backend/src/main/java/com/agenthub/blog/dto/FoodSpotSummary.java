package com.agenthub.blog.dto;

import java.time.LocalDateTime;

/**
 * 店铺总览条目：把同一家店的所有公开打卡聚合成一条，用于地图与城市筛选。
 *
 * <p>只统计 visibility=public 的打卡；坐标为 GCJ-02，没有定位的店经纬度为 null，
 * 前端会把它们归到「未定位」列表而不是硬塞进地图。</p>
 */
public record FoodSpotSummary(
        String id,
        String name,
        String address,
        String city,
        Double latitude,
        Double longitude,
        String category,
        Integer pricePerPerson,
        long goodCount,
        long badCount,
        long checkinCount,
        Double avgRating,
        String coverUrl,
        String coverType,
        String lastVerdict,
        LocalDateTime lastAt) {
}
