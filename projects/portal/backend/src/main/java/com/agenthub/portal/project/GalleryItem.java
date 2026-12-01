package com.agenthub.portal.project;

import com.agenthub.portal.content.MediaRef;
import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;

/**
 * 图库项：新的 {@code media} 引用与旧的 {@code {type,url,caption}} 两种形态都接受。
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record GalleryItem(MediaRef media, String caption, String credit, String layout) {

    @JsonCreator
    public static GalleryItem create(@JsonProperty("media") MediaRef media,
                                     @JsonProperty("url") String url,
                                     @JsonProperty("type") String type,
                                     @JsonProperty("caption") String caption,
                                     @JsonProperty("credit") String credit,
                                     @JsonProperty("layout") String layout) {
        MediaRef ref = media;
        if ((ref == null || ref.isEmpty()) && url != null && !url.isBlank()) {
            ref = MediaRef.ofUrl(url.trim());
        }
        if (ref == null || ref.isEmpty()) {
            return null;
        }
        return new GalleryItem(ref, caption, credit, layout);
    }

    public static GalleryItem of(MediaRef media) {
        return new GalleryItem(media, null, null, null);
    }
}
