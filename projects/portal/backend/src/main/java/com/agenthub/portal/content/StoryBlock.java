package com.agenthub.portal.content;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.util.List;

/**
 * 叙事块：站点关于页与项目案例页共用同一套语义块，由前端设计系统决定排版。
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record StoryBlock(
        String id,
        String type,
        String title,
        String text,
        MediaRef media,
        @JsonInclude(JsonInclude.Include.NON_EMPTY) List<MediaRef> items,
        String layout,
        String tone,
        @JsonInclude(JsonInclude.Include.NON_EMPTY) List<Stat> stats,
        String url,
        String source) {

    public StoryBlock {
        items = items == null ? List.of() : List.copyOf(items);
        stats = stats == null ? List.of() : List.copyOf(stats);
        type = type == null || type.isBlank() ? "text" : type;
    }

    public record Stat(String value, String label) {
    }

    public boolean isEmpty() {
        return (text == null || text.isBlank())
                && (title == null || title.isBlank())
                && (media == null || media.isEmpty())
                && items.isEmpty()
                && stats.isEmpty()
                && (url == null || url.isBlank());
    }
}
