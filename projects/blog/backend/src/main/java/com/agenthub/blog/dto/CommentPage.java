package com.agenthub.blog.dto;

import java.util.List;

public record CommentPage(long total, int page, int size, List<CommentView> items) {
}
