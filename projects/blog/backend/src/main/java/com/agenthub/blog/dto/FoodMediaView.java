package com.agenthub.blog.dto;

/**
 * 打卡媒体：图片或视频，type 决定前端渲染方式。
 */
public record FoodMediaView(String type, String url) {
}
