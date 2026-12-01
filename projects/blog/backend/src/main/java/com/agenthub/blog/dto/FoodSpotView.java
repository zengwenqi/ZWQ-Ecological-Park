package com.agenthub.blog.dto;

/**
 * 店铺卡片：坐标为 GCJ-02，未定位时经纬度为 null。
 */
public record FoodSpotView(
        String id,
        String name,
        String address,
        String city,
        Double latitude,
        Double longitude,
        String category,
        Integer pricePerPerson) {
}
