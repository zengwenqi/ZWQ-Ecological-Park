package com.agenthub.blog.dto;

import java.util.List;

public record MomentPage(long total, int page, int size, List<MomentView> items) {
}
