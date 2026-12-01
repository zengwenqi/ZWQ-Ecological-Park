package com.agenthub.portal.media;

import com.agenthub.portal.content.MediaRef;
import com.agenthub.portal.content.SiteContent;
import com.agenthub.portal.content.StoryBlock;
import com.agenthub.portal.project.GalleryItem;
import com.agenthub.portal.project.ProjectView;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import org.springframework.stereotype.Component;

/**
 * 引用解析：内容里只存资产 ID，公开接口返回带 url / srcset / 宽高 / 主色 的媒体。
 *
 * <p>资产缺失或已被彻底删除时保留宿主内容不报错，前台降级为占位；旧 URL 字符串原样透传。</p>
 */
@Component
public class MediaReferenceResolver {

    private final MediaMetadataStore store;

    public MediaReferenceResolver(MediaMetadataStore store) {
        this.store = store;
    }

    public MediaRef resolve(MediaRef ref) {
        if (ref == null || ref.isEmpty()) {
            return null;
        }
        if (!ref.hasAsset()) {
            return ref;
        }
        Optional<MediaAsset> found = store.find(ref.asset());
        if (found.isEmpty()) {
            return ref;
        }
        MediaAsset asset = found.get();
        if (asset.trashed()) {
            return ref;
        }
        MediaAsset.Original original = asset.original();
        if (original == null) {
            return ref;
        }

        String url = "/portal/v1/media/" + original.key();
        List<MediaRef.Src> srcset = new ArrayList<>();
        for (MediaAsset.Variant variant : asset.variants()) {
            srcset.add(new MediaRef.Src("/portal/v1/media/" + variant.key(),
                    variant.width(), variant.format()));
        }
        if (original.width() != null && original.width() > 0) {
            srcset.add(new MediaRef.Src(url, original.width(), formatOf(original.contentType())));
        }
        srcset.sort(Comparator.comparingInt(MediaRef.Src::width));

        MediaAsset.Meta meta = asset.meta();
        String alt = ref.alt() == null || ref.alt().isBlank() ? meta.alt() : ref.alt();
        String caption = ref.caption() != null ? ref.caption() : meta.caption();
        String credit = ref.credit() != null ? ref.credit() : meta.credit();
        MediaRef.Focal focal = ref.focal() != null ? ref.focal() : meta.focal();

        return new MediaRef(asset.id(), url, alt, caption, credit, focal,
                ref.ratio(), ref.decorative(), asset.kind(), List.copyOf(srcset),
                original.width(), original.height(), meta.dominant(), meta.blurhash());
    }

    public SiteContent resolveSite(SiteContent content) {
        if (content == null) {
            return null;
        }
        SiteContent.SiteInfo site = content.site();
        SiteContent.SiteInfo nextSite = site == null ? null : new SiteContent.SiteInfo(
                site.name(), site.owner(), site.title(), site.description(),
                resolve(site.logo()), resolve(site.ogImage()), resolve(site.favicon()));

        SiteContent.Hero hero = content.hero();
        SiteContent.Hero nextHero = hero == null ? null : new SiteContent.Hero(
                hero.eyebrow(), hero.title(), hero.subtitle(), hero.primaryCta(), hero.secondaryCta(),
                resolve(hero.image()), resolve(hero.portrait()), hero.imageLayout());

        SiteContent.Now now = content.now();
        SiteContent.Now nextNow = now == null ? null : new SiteContent.Now(
                now.status(), now.main(), now.recent(), now.next(), now.updatedAt(),
                resolve(now.image()));

        return new SiteContent(nextSite, nextHero, nextNow, content.stack(), content.timeline(),
                content.contact(), content.aboutMarkdown(), resolveBlocks(content.story()));
    }

    public List<StoryBlock> resolveBlocks(List<StoryBlock> blocks) {
        if (blocks == null || blocks.isEmpty()) {
            return List.of();
        }
        List<StoryBlock> resolved = new ArrayList<>(blocks.size());
        for (StoryBlock block : blocks) {
            if (block == null) {
                continue;
            }
            List<MediaRef> items = block.items().stream()
                    .map(this::resolve)
                    .filter(item -> item != null)
                    .toList();
            resolved.add(new StoryBlock(block.id(), block.type(), block.title(), block.text(),
                    resolve(block.media()), items, block.layout(), block.tone(),
                    block.stats(), block.url(), block.source()));
        }
        return List.copyOf(resolved);
    }

    public ProjectView resolveProject(ProjectView view) {
        if (view == null) {
            return null;
        }
        List<GalleryItem> gallery = view.gallery().stream()
                .map(item -> new GalleryItem(resolve(item.media()), item.caption(), item.credit(), item.layout()))
                .toList();
        return new ProjectView(view.id(), view.name(), view.tagline(), view.description(), view.kind(),
                view.status(), view.url(), view.repo(), view.docs(), view.year(), view.stack(), view.accent(),
                resolve(view.cover()), view.featured(), view.order(), view.sso(), view.links(), gallery,
                resolveBlocks(view.story()), view.hidden());
    }

    private String formatOf(String contentType) {
        if (contentType == null) {
            return null;
        }
        int slash = contentType.indexOf('/');
        String value = slash < 0 ? contentType : contentType.substring(slash + 1);
        int semicolon = value.indexOf(';');
        return semicolon < 0 ? value : value.substring(0, semicolon);
    }
}
