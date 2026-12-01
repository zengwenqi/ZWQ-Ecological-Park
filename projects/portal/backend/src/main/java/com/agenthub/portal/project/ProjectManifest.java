package com.agenthub.portal.project;

import com.agenthub.portal.content.MediaRef;
import com.agenthub.portal.content.StoryBlock;
import java.util.List;

/**
 * manifest 原始结构；默认值与校验在 {@link ManifestService} 中处理。
 *
 * <p>封面、图库与叙事都引用媒体资产，URL 由服务端解析；旧数据里的字符串 URL 仍可读取。</p>
 */
public record ProjectManifest(
        String id,
        String name,
        String tagline,
        String description,
        String kind,
        String status,
        String url,
        String repo,
        String docs,
        Integer year,
        List<String> stack,
        String accent,
        MediaRef cover,
        Boolean featured,
        Integer order,
        Boolean sso,
        Boolean hidden,
        List<Link> links,
        List<GalleryItem> gallery,
        List<StoryBlock> story) {

    public record Link(String label, String url) {
    }
}
