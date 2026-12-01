package com.agenthub.blog.dto;

import java.util.List;

public record FoodPage(long total, int page, int size, List<FoodCheckinView> items) {
}
