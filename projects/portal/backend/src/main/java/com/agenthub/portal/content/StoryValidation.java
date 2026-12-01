package com.agenthub.portal.content;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * 叙事块校验：站点与项目共用，保存前给出可读的错误信息。
 */
public final class StoryValidation {

    public static final int MAX_BLOCKS = 30;
    public static final Set<String> TYPES = Set.of(
            "text", "image", "imageText", "gallery", "video", "quote", "stats", "cta", "divider");
    public static final Set<String> LAYOUTS = Set.of("contained", "full", "left", "right", "grid", "carousel");
    public static final Set<String> TONES = Set.of("normal", "muted", "accent");

    private StoryValidation() {
    }

    public static List<String> validate(List<StoryBlock> blocks) {
        List<String> issues = new ArrayList<>();
        if (blocks == null) {
            return issues;
        }
        if (blocks.size() > MAX_BLOCKS) {
            issues.add("叙事最多 " + MAX_BLOCKS + " 块");
            return issues;
        }
        for (int index = 0; index < blocks.size(); index += 1) {
            StoryBlock block = blocks.get(index);
            String prefix = "第 " + (index + 1) + " 块";
            if (block == null) {
                issues.add(prefix + "为空");
                continue;
            }
            if (!TYPES.contains(block.type())) {
                issues.add(prefix + " 类型不支持：" + block.type());
                continue;
            }
            if (block.tone() != null && !block.tone().isBlank() && !TONES.contains(block.tone())) {
                issues.add(prefix + " tone 只能是 normal / muted / accent");
            }
            switch (block.type()) {
                case "text" -> {
                    if (blank(block.text())) {
                        issues.add(prefix + " 需要正文");
                    } else if (block.text().length() > 800) {
                        issues.add(prefix + " 正文最多 800 字符");
                    }
                }
                case "image" -> {
                    checkMedia(block.media(), prefix + " 需要选择图片", issues);
                }
                case "imageText" -> {
                    if (blank(block.title())) {
                        issues.add(prefix + " 需要小标题");
                    }
                    if (blank(block.text())) {
                        issues.add(prefix + " 需要正文");
                    }
                    checkMedia(block.media(), prefix + " 需要选择图片", issues);
                    if (block.layout() != null && !Set.of("left", "right").contains(block.layout())) {
                        issues.add(prefix + " layout 只能是 left / right");
                    }
                }
                case "gallery" -> {
                    if (block.items().size() < 2) {
                        issues.add(prefix + " 图库至少 2 张");
                    } else if (block.items().size() > 9) {
                        issues.add(prefix + " 图库最多 9 张");
                    }
                    for (MediaRef item : block.items()) {
                        checkMedia(item, prefix + " 图库存在无效图片", issues);
                    }
                }
                case "video" -> checkMedia(block.media(), prefix + " 需要选择视频", issues);
                case "quote" -> {
                    if (blank(block.text())) {
                        issues.add(prefix + " 需要引言内容");
                    }
                }
                case "stats" -> {
                    if (block.stats().size() < 2 || block.stats().size() > 4) {
                        issues.add(prefix + " 数据块需要 2–4 组数字");
                    }
                    for (StoryBlock.Stat stat : block.stats()) {
                        if (stat == null || blank(stat.value()) || blank(stat.label())) {
                            issues.add(prefix + " 每组数据需要数值与说明");
                            break;
                        }
                    }
                }
                case "cta" -> {
                    if (blank(block.title())) {
                        issues.add(prefix + " 需要标题");
                    }
                    if (!link(block.url())) {
                        issues.add(prefix + " 链接需为站内路径或 http(s) 地址");
                    }
                }
                default -> {
                    // divider 无额外约束
                }
            }
        }
        return issues;
    }

    public static boolean validRef(MediaRef ref) {
        if (ref == null || ref.isEmpty()) {
            return false;
        }
        if (ref.hasAsset()) {
            return true;
        }
        String url = ref.url();
        return url.startsWith("http://") || url.startsWith("https://")
                || url.startsWith("/portal/v1/media/") || url.startsWith("/media/");
    }

    private static void checkMedia(MediaRef ref, String message, List<String> issues) {
        if (!validRef(ref)) {
            issues.add(message);
        }
    }

    private static boolean link(String value) {
        if (blank(value)) {
            return false;
        }
        return value.startsWith("http://") || value.startsWith("https://") || value.startsWith("/");
    }

    private static boolean blank(String value) {
        return value == null || value.isBlank();
    }
}
