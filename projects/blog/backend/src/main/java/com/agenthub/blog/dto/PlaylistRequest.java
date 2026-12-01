package com.agenthub.blog.dto;

/**
 * 歌单创建 / 更新入参；更新时字段为空表示不改。
 */
public record PlaylistRequest(
        String name,
        String description,
        Boolean visibility) {
}
