package com.agenthub.blog.dto;

import java.time.LocalDateTime;

public record FollowView(long followeeId, LocalDateTime createdAt) {
}
