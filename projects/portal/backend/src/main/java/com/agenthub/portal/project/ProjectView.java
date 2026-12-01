package com.agenthub.portal.project;

import com.agenthub.portal.content.MediaRef;
import com.agenthub.portal.content.StoryBlock;
import com.fasterxml.jackson.annotation.JsonIgnore;
import java.util.List;

/**
 * 对外项目视图：媒体已解析为可直接渲染的地址，hidden 不参与序列化。
 */
public record ProjectView(
        String id,
        String name,
        String tagline,
        String description,
        String kind,
        String status,
        String url,
        String repo,
        String docs,
        int year,
        List<String> stack,
        String accent,
        MediaRef cover,
        boolean featured,
        int order,
        boolean sso,
        List<ProjectManifest.Link> links,
        List<GalleryItem> gallery,
        List<StoryBlock> story,
        @JsonIgnore boolean hidden) {
}
