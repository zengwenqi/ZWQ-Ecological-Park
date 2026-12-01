package com.agenthub.blog.dto;

/**
 * 加入待打卡：checkinId 一键种草时必填，也可直接指定 spotId。
 */
public record FoodWantRequest(String checkinId, String spotId, String note) {
}
