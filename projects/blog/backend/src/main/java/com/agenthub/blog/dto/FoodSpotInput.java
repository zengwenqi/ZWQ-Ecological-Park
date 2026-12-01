package com.agenthub.blog.dto;

/**
 * 发布时的店铺信息：既支持复用已有店铺 id，也支持直接填写新店。
 */
public record FoodSpotInput(
        String id,
        String name,
        String address,
        String city,
        Double latitude,
        Double longitude,
        String category,
        Integer pricePerPerson) {
}
