package com.agenthub.blog.dto;

import java.util.List;

public record FoodAlbumPage(long total, int page, int size, List<FoodAlbumItem> items) {
}
