package com.agenthub.blog.dto;

/** 城市聚合：公开打卡里出现过的城市及记录数，用于广场顶部的城市筛选。 */
public record FoodCityView(String city, long count, long spotCount) {
}
