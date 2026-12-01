package com.agenthub.blog.dto;

public record AdminPage<T>(long total, int page, int size, java.util.List<T> items) {
}
