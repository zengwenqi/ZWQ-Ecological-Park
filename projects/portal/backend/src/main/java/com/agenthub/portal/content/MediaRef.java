package com.agenthub.portal.content;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
import java.util.List;

/**
 * 内容里的媒体引用：只存“用哪个资产、怎么展示”，URL / 尺寸 / srcset 由服务端解析。
 *
 * <p>兼容旧数据：字段本身是字符串（裸 URL）时也能反序列化；解析后的只读字段
 * （kind / srcset / width / height / dominant）不会写回内容文档。</p>
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
@JsonDeserialize(using = MediaRefDeserializer.class)
public record MediaRef(
        String asset,
        String url,
        String alt,
        String caption,
        String credit,
        Focal focal,
        String ratio,
        Boolean decorative,
        String kind,
        List<Src> srcset,
        Integer width,
        Integer height,
        String dominant,
        String blurhash) {

    public MediaRef {
        alt = alt == null ? "" : alt;
        srcset = srcset == null ? null : List.copyOf(srcset);
    }

    public record Focal(Double x, Double y) {
        public Focal {
            x = x == null ? 0.5 : Math.max(0, Math.min(1, x));
            y = y == null ? 0.5 : Math.max(0, Math.min(1, y));
        }
    }

    public record Src(String url, int width, String format) {
    }

    /** 纯引用占位，供编辑器新建时使用 */
    public static MediaRef of(String asset) {
        return new MediaRef(asset, null, "", null, null, null, null, null, null, null, null, null, null, null);
    }

    public static MediaRef ofUrl(String url) {
        return new MediaRef(null, url, "", null, null, null, null, null, null, null, null, null, null, null);
    }

    public boolean hasAsset() {
        return asset != null && !asset.isBlank();
    }

    public boolean hasUrl() {
        return url != null && !url.isBlank();
    }

    public boolean isEmpty() {
        return !hasAsset() && !hasUrl();
    }

    public boolean isDecorative() {
        return Boolean.TRUE.equals(decorative);
    }

    public String altOr(String fallback) {
        return alt == null || alt.isBlank() ? (fallback == null ? "" : fallback) : alt;
    }
}
