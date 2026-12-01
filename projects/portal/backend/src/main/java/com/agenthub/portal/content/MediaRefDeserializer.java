package com.agenthub.portal.content;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.databind.DeserializationContext;
import com.fasterxml.jackson.databind.JsonDeserializer;
import com.fasterxml.jackson.databind.JsonNode;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

/**
 * 同时接受字符串与对象两种形态：
 *
 * <pre>
 * cover: /portal/v1/media/portal/2026/11/x.jpg
 * cover: { asset: 01J..., alt: 工作台, focal: { x: 0.6, y: 0.4 } }
 * </pre>
 */
public class MediaRefDeserializer extends JsonDeserializer<MediaRef> {

    @Override
    public MediaRef deserialize(JsonParser parser, DeserializationContext context) throws IOException {
        JsonNode node = parser.readValueAsTree();
        if (node == null || node.isNull()) {
            return null;
        }
        if (node.isTextual()) {
            String url = node.asText();
            return url == null || url.isBlank() ? null : MediaRef.ofUrl(url.trim());
        }
        if (!node.isObject()) {
            return null;
        }

        String asset = text(node, "asset");
        String url = text(node, "url");
        String alt = text(node, "alt");
        String caption = text(node, "caption");
        String credit = text(node, "credit");
        String ratio = text(node, "ratio");
        Boolean decorative = node.hasNonNull("decorative") ? node.get("decorative").asBoolean() : null;

        MediaRef.Focal focal = null;
        JsonNode focalNode = node.get("focal");
        if (focalNode != null && focalNode.isObject()) {
            focal = new MediaRef.Focal(number(focalNode, "x"), number(focalNode, "y"));
        }

        String kind = text(node, "kind");
        Integer width = integer(node, "width");
        Integer height = integer(node, "height");
        String dominant = text(node, "dominant");
        String blurhash = text(node, "blurhash");

        List<MediaRef.Src> srcset = null;
        JsonNode srcsetNode = node.get("srcset");
        if (srcsetNode != null && srcsetNode.isArray() && !srcsetNode.isEmpty()) {
            srcset = new ArrayList<>();
            for (JsonNode item : srcsetNode) {
                String srcUrl = text(item, "url");
                if (srcUrl == null) {
                    continue;
                }
                int srcWidth = item.hasNonNull("width") ? item.get("width").asInt() : 0;
                srcset.add(new MediaRef.Src(srcUrl, srcWidth, text(item, "format")));
            }
        }

        if (asset == null && url == null) {
            return null;
        }
        return new MediaRef(asset, url, alt, caption, credit, focal, ratio, decorative,
                kind, srcset, width, height, dominant, blurhash);
    }

    private static String text(JsonNode node, String field) {
        JsonNode value = node.get(field);
        return value == null || value.isNull() ? null : value.asText();
    }

    private static Double number(JsonNode node, String field) {
        JsonNode value = node.get(field);
        return value == null || value.isNull() || !value.isNumber() ? null : value.asDouble();
    }

    private static Integer integer(JsonNode node, String field) {
        JsonNode value = node.get(field);
        return value == null || value.isNull() || !value.isNumber() ? null : value.asInt();
    }
}
