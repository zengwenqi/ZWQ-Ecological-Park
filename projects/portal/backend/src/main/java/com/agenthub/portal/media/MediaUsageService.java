package com.agenthub.portal.media;

import com.agenthub.portal.content.MediaRef;
import com.agenthub.portal.content.SiteContent;
import com.agenthub.portal.content.SiteContentService;
import com.agenthub.portal.content.StoryBlock;
import com.agenthub.portal.project.GalleryItem;
import com.agenthub.portal.project.ManifestService;
import com.agenthub.portal.project.ProjectManifest;
import java.util.ArrayList;
import java.util.List;
import org.springframework.stereotype.Component;

/**
 * 使用位置追踪：查一张图/一段视频被哪些站点字段、哪个项目、哪个叙事块引用。
 *
 * <p>规模很小，直接扫描当前内容快照，不额外维护反向索引，避免两份数据不同步。</p>
 */
@Component
public class MediaUsageService {

    private final SiteContentService siteContentService;
    private final ManifestService manifestService;

    public MediaUsageService(SiteContentService siteContentService, ManifestService manifestService) {
        this.siteContentService = siteContentService;
        this.manifestService = manifestService;
    }

    public record Usage(String scope, String targetId, String label, String path) {
    }

    public List<Usage> usage(String assetId) {
        if (assetId == null || assetId.isBlank()) {
            return List.of();
        }
        List<Usage> usages = new ArrayList<>();
        collectSite(assetId, usages);
        for (ProjectManifest project : manifestService.rawAll()) {
            collectProject(assetId, project, usages);
        }
        return List.copyOf(usages);
    }

    public boolean inUse(String assetId) {
        return !usage(assetId).isEmpty();
    }

    private void collectSite(String assetId, List<Usage> usages) {
        SiteContent site = siteContentService.get();
        if (site == null) {
            return;
        }
        String label = site.site() == null ? "站点" : "站点 · " + site.site().name();
        if (site.site() != null) {
            match(assetId, site.site().logo(), usages, "site", "site", label, "站点 Logo");
            match(assetId, site.site().ogImage(), usages, "site", "site", label, "社交分享图");
            match(assetId, site.site().favicon(), usages, "site", "site", label, "站点图标");
        }
        if (site.hero() != null) {
            match(assetId, site.hero().image(), usages, "site", "hero", label, "首屏主视觉");
            match(assetId, site.hero().portrait(), usages, "site", "hero", label, "首屏人物照");
        }
        if (site.now() != null) {
            match(assetId, site.now().image(), usages, "site", "now", label, "近况配图");
        }
        collectBlocks(assetId, site.story(), "site", "site", label, usages);
    }

    private void collectProject(String assetId, ProjectManifest project, List<Usage> usages) {
        if (project == null) {
            return;
        }
        String label = "项目 · " + (project.name() == null ? project.id() : project.name());
        match(assetId, project.cover(), usages, "project", project.id(), label, "封面");
        if (project.gallery() != null) {
            for (int index = 0; index < project.gallery().size(); index += 1) {
                GalleryItem item = project.gallery().get(index);
                match(assetId, item == null ? null : item.media(), usages, "project", project.id(),
                        label, "图库第 " + (index + 1) + " 项");
            }
        }
        collectBlocks(assetId, project.story(), "project", project.id(), label, usages);
    }

    private void collectBlocks(String assetId, List<StoryBlock> blocks, String scope, String targetId,
                               String label, List<Usage> usages) {
        if (blocks == null) {
            return;
        }
        for (int index = 0; index < blocks.size(); index += 1) {
            StoryBlock block = blocks.get(index);
            if (block == null) {
                continue;
            }
            String blockLabel = "叙事第 " + (index + 1) + " 块"
                    + (block.title() == null || block.title().isBlank() ? "" : " · " + block.title());
            match(assetId, block.media(), usages, scope, targetId, label, blockLabel);
            for (int item = 0; item < block.items().size(); item += 1) {
                match(assetId, block.items().get(item), usages, scope, targetId, label,
                        blockLabel + " · 第 " + (item + 1) + " 张");
            }
        }
    }

    private void match(String assetId, MediaRef ref, List<Usage> usages,
                       String scope, String targetId, String label, String path) {
        if (ref != null && assetId.equals(ref.asset())) {
            usages.add(new Usage(scope, targetId, label, path));
        }
    }
}
