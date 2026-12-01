package com.agenthub.portal.feed;

import com.agenthub.portal.config.BlogProperties;
import com.fasterxml.jackson.databind.JsonNode;
import java.util.ArrayList;
import java.util.List;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

/**
 * 博客公开文章列表的只读客户端；任何异常向上抛，由 FeedService 决定降级。
 */
@Component
public class BlogFeedClient {

    private final RestClient client;
    private final String frontendBase;

    public BlogFeedClient(BlogProperties properties) {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(properties.connectTimeoutMs());
        factory.setReadTimeout(properties.readTimeoutMs());
        this.client = RestClient.builder()
                .baseUrl(properties.baseUrl())
                .requestFactory(factory)
                .build();
        this.frontendBase = properties.frontendBase();
    }

    public RawPage fetch(int page, int size) {
        JsonNode body = client.get()
                .uri(builder -> builder.path("/blog/v1/articles")
                        .queryParam("page", page)
                        .queryParam("size", size)
                        .build())
                .retrieve()
                .body(JsonNode.class);
        if (body == null || body.path("code").asInt(-1) != 0) {
            throw new IllegalStateException("博客返回非成功响应");
        }
        JsonNode data = body.path("data");
        List<WritingItem> items = new ArrayList<>();
        for (JsonNode node : data.path("items")) {
            String slug = node.path("slug").asText("");
            if (slug.isBlank()) {
                continue;
            }
            List<String> tags = new ArrayList<>();
            for (JsonNode tag : node.path("tags")) {
                tags.add(tag.asText());
            }
            items.add(new WritingItem(
                    node.path("id").asText(""),
                    slug,
                    node.path("title").asText(""),
                    node.hasNonNull("description") ? node.get("description").asText() : null,
                    tags,
                    node.hasNonNull("publishedAt") ? node.get("publishedAt").asText() : null,
                    node.path("viewCount").asLong(0),
                    frontendBase + "/posts/" + slug));
        }
        return new RawPage(
                data.path("total").asLong(0),
                data.path("page").asInt(page),
                data.path("size").asInt(size),
                items);
    }

    public record RawPage(long total, int page, int size, List<WritingItem> items) {
    }
}
