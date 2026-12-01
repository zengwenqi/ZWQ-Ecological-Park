package com.agenthub.blog.dto;

import java.util.List;

/**
 * 发布 / 编辑食记：verdict 取 good / bad，visibility 取 public / private。
 */
public record FoodCheckinRequest(
        FoodSpotInput spot,
        String verdict,
        Integer rating,
        String content,
        List<FoodMediaView> media,
        String visibility) {
}
