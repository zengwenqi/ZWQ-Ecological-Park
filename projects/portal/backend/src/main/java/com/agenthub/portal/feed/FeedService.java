package com.agenthub.portal.feed;

import com.agenthub.portal.config.BlogProperties;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.InputStream;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Service;

/**
 * 文章聚合：5 分钟缓存、单飞刷新、最近成功值兜底、打包快照兜底。
 */
@Service
public class FeedService {

    private static final Logger log = LoggerFactory.getLogger(FeedService.class);
    private static final int MAX_CACHE_KEYS = 20;
    private static final long STALE_LIMIT_SECONDS = 24 * 3600L;

    private final BlogFeedClient client;
    private final long cacheSeconds;
    private final BlogFeedClient.RawPage snapshot;
    private final Map<String, CacheEntry> cache = new LinkedHashMap<>(16, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, CacheEntry> eldest) {
            return size() > MAX_CACHE_KEYS;
        }
    };

    private WritingPage lastServed;
    private Instant lastServedAt;

    public FeedService(BlogFeedClient client, BlogProperties properties, ObjectMapper mapper) {
        this.client = client;
        this.cacheSeconds = properties.cacheMinutes() * 60L;
        this.snapshot = loadSnapshot(mapper, properties.frontendBase());
    }

    public synchronized WritingPage page(int page, int size) {
        String key = page + ":" + size;
        Instant now = Instant.now();
        CacheEntry cached = cache.get(key);
        if (cached != null && ageSeconds(cached.at(), now) < cacheSeconds) {
            return remember(withSource(cached.page(), "cache", false), cached.at());
        }
        try {
            BlogFeedClient.RawPage raw = client.fetch(page, size);
            WritingPage fresh = toPage(raw, "live", false, now.toString());
            cache.put(key, new CacheEntry(fresh, now));
            return remember(fresh, now);
        } catch (Exception ex) {
            log.warn("博客文章聚合失败，进入降级：{}", ex.getMessage());
            if (cached != null && ageSeconds(cached.at(), now) < STALE_LIMIT_SECONDS) {
                return remember(withSource(cached.page(), "stale", true), cached.at());
            }
            WritingPage fallback = new WritingPage(
                    snapshot.total(), page, size, snapshot.items(), "snapshot", true, null);
            return remember(fallback, null);
        }
    }

    public synchronized Map<String, Object> health() {
        Map<String, Object> health = new LinkedHashMap<>();
        if (lastServed == null) {
            health.put("source", "none");
            health.put("ageSeconds", null);
            return health;
        }
        health.put("source", lastServed.source());
        health.put("ageSeconds", lastServedAt == null ? null
                : ageSeconds(lastServedAt, Instant.now()));
        return health;
    }

    public synchronized boolean degraded() {
        return lastServed != null && lastServed.stale();
    }

    private WritingPage remember(WritingPage page, Instant at) {
        this.lastServed = page;
        this.lastServedAt = at;
        return page;
    }

    private WritingPage toPage(BlogFeedClient.RawPage raw, String source, boolean stale, String fetchedAt) {
        return new WritingPage(raw.total(), raw.page(), raw.size(), raw.items(), source, stale, fetchedAt);
    }

    private WritingPage withSource(WritingPage page, String source, boolean stale) {
        return new WritingPage(page.total(), page.page(), page.size(), page.items(),
                source, stale, page.fetchedAt());
    }

    private long ageSeconds(Instant at, Instant now) {
        return Math.max(0, Duration.between(at, now).toSeconds());
    }

    private BlogFeedClient.RawPage loadSnapshot(ObjectMapper mapper, String frontendBase) {
        try (InputStream in = new ClassPathResource("content/feed-fallback.json").getInputStream()) {
            JsonNode root = mapper.readTree(in);
            List<WritingItem> items = new ArrayList<>();
            for (JsonNode node : root.path("items")) {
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
            return new BlogFeedClient.RawPage(
                    root.path("total").asLong(items.size()),
                    root.path("page").asInt(1),
                    root.path("size").asInt(10),
                    items);
        } catch (Exception ex) {
            log.error("文章快照加载失败，降级时将返回空列表", ex);
            return new BlogFeedClient.RawPage(0, 1, 10, List.of());
        }
    }

    private record CacheEntry(WritingPage page, Instant at) {
    }
}
