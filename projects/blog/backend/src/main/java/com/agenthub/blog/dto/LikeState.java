package com.agenthub.blog.dto;

/**
 * @param count  该目标当前的点赞总数
 * @param liked  当前访客是否已点赞
 */
public record LikeState(long count, boolean liked) {
}
