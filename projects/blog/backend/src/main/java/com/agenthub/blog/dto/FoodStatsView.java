package com.agenthub.blog.dto;

/**
 * 食记统计：公共广场用 spot/good/bad，登录用户额外带自己的三块数字。
 */
public record FoodStatsView(
        long spotCount,
        long goodCount,
        long badCount,
        long wantCount,
        long mineGood,
        long mineBad,
        long mineWant) {
}
