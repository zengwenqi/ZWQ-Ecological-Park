package com.agenthub.portal.content;

import java.util.List;

/**
 * 站点叙事内容，来自 {@code meta/site.yml}。
 *
 * <p>媒体字段全部是 {@link MediaRef}，服务端在公开接口里解析成可直接渲染的地址；
 * {@code aboutMarkdown} 保留给旧内容，{@code story} 非空时优先渲染块式叙事。</p>
 */
public record SiteContent(
        SiteInfo site,
        Hero hero,
        Now now,
        List<StackGroup> stack,
        List<TimelineItem> timeline,
        List<Contact> contact,
        String aboutMarkdown,
        List<StoryBlock> story) {

    public SiteContent {
        stack = stack == null ? List.of() : List.copyOf(stack);
        timeline = timeline == null ? List.of() : List.copyOf(timeline);
        contact = contact == null ? List.of() : List.copyOf(contact);
        aboutMarkdown = aboutMarkdown == null ? "" : aboutMarkdown;
        story = story == null ? List.of() : List.copyOf(story);
    }

    public record SiteInfo(String name, String owner, String title, String description,
                           MediaRef logo, MediaRef ogImage, MediaRef favicon) {
    }

    public record Hero(String eyebrow, String title, String subtitle, Cta primaryCta, Cta secondaryCta,
                       MediaRef image, MediaRef portrait, String imageLayout) {
    }

    public record Cta(String label, String href) {
    }

    public record Now(String status, String main, String recent, String next, String updatedAt,
                      MediaRef image) {
    }

    public record StackGroup(String group, List<String> items) {
        public StackGroup {
            items = items == null ? List.of() : List.copyOf(items);
        }
    }

    public record TimelineItem(String date, String title, String description, String type) {
    }

    public record Contact(String label, String value, String href) {
    }
}
