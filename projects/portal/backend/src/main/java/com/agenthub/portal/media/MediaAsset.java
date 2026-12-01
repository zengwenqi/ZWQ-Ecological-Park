package com.agenthub.portal.media;

import com.agenthub.portal.content.MediaRef;
import com.fasterxml.jackson.annotation.JsonInclude;
import java.time.Instant;
import java.util.List;

/**
 * 媒体资产：原图 + 元数据 + 变体 + 回收站状态。
 *
 * <p>元数据 sidecar 落在 {@code meta/media/{id}.json}，资产 ID 时间无关但稳定，
 * 内容只引用 ID，所以替换原图不会让内容里的地址失效。</p>
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record MediaAsset(
        String id,
        String status,
        String kind,
        Original original,
        Meta meta,
        @JsonInclude(JsonInclude.Include.NON_EMPTY) List<Variant> variants,
        Video video,
        @JsonInclude(JsonInclude.Include.NON_EMPTY) List<String> warnings,
        String trashedAt) {

    public static final String STATUS_ACTIVE = "active";
    public static final String STATUS_TRASHED = "trashed";
    public static final String STATUS_PROCESSING = "processing";

    public MediaAsset {
        status = status == null || status.isBlank() ? STATUS_ACTIVE : status;
        kind = kind == null || kind.isBlank() ? "image" : kind;
        variants = variants == null ? List.of() : List.copyOf(variants);
        warnings = warnings == null ? List.of() : List.copyOf(warnings);
        meta = meta == null ? new Meta(null, "", null, null, null, List.of(), null, null, null, null) : meta;
    }

    public MediaAsset(String id, String status, String kind, Original original, Meta meta,
                      List<Variant> variants, Video video, List<String> warnings) {
        this(id, status, kind, original, meta, variants, video, warnings, null);
    }

    public record Original(String key,
                           String filename,
                           String contentType,
                           long bytes,
                           Integer width,
                           Integer height,
                           String sha256,
                           String uploadedAt,
                           String uploadedBy,
                           String source) {
    }

    public record Meta(String title,
                       String alt,
                       String caption,
                       String credit,
                       String license,
                       List<String> tags,
                       String collectionId,
                       MediaRef.Focal focal,
                       String dominant,
                       String blurhash) {
        public Meta {
            alt = alt == null ? "" : alt;
            tags = tags == null ? List.of() : List.copyOf(tags);
        }
    }

    public record Variant(String preset,
                          String key,
                          int width,
                          int height,
                          String format,
                          long bytes) {
    }

    public record Video(Long durationMs, String posterAssetId, Boolean hasAudio) {
    }

    /** 前台可直接使用的原图地址 */
    public String url() {
        return original == null ? "" : "/portal/v1/media/" + original.key();
    }

    public String variantUrl(String preset) {
        return variants.stream()
                .filter(variant -> variant.preset().equals(preset))
                .findFirst()
                .map(variant -> "/portal/v1/media/" + variant.key())
                .orElse(url());
    }

    public boolean trashed() {
        return STATUS_TRASHED.equals(status);
    }

    public MediaAsset withStatus(String next) {
        String nextTrashedAt = STATUS_TRASHED.equals(next)
                ? (trashedAt == null ? Instant.now().toString() : trashedAt)
                : null;
        return new MediaAsset(id, next, kind, original, meta, variants, video, warnings, nextTrashedAt);
    }

    public MediaAsset withMeta(Meta next) {
        return new MediaAsset(id, status, kind, original, next, variants, video, warnings, trashedAt);
    }

    public MediaAsset withOriginalAndAnalysis(Original nextOriginal, Meta nextMeta,
                                              List<Variant> nextVariants, List<String> nextWarnings) {
        return new MediaAsset(id, status, kind, nextOriginal, nextMeta, nextVariants, video, nextWarnings,
                trashedAt);
    }
}
