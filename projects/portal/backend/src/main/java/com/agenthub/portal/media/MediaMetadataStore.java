package com.agenthub.portal.media;

import com.agenthub.portal.common.error.ApiException;
import com.agenthub.portal.storage.MinioContentStore;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * 资产元数据仓库：每份资产一个 JSON sidecar，集合单独一份。
 *
 * <p>与站点内容共用 {@link MinioContentStore}，写内容与写元数据走同一条链路；
 * 进程内做一层只读缓存，写入时立即失效。</p>
 */
@Component
public class MediaMetadataStore {

    private static final Logger log = LoggerFactory.getLogger(MediaMetadataStore.class);
    private static final String PREFIX = "meta/media/";
    private static final String COLLECTIONS_KEY = PREFIX + "collections.json";
    private static final String CONTENT_TYPE = "application/json; charset=utf-8";
    private static final Pattern ID_PATTERN = Pattern.compile("^[a-zA-Z0-9-]{6,64}$");
    private static final Pattern FILE_PATTERN = Pattern.compile("^[a-f0-9-]{8,64}\\.json$");

    private final MinioContentStore store;
    private final ObjectMapper mapper;
    private final ConcurrentHashMap<String, Optional<MediaAsset>> cache = new ConcurrentHashMap<>();

    public MediaMetadataStore(MinioContentStore store, ObjectMapper mapper) {
        this.store = store;
        this.mapper = mapper;
    }

    public record Collection(String id, String name, int order, String createdAt) {
        public Collection {
            name = name == null || name.isBlank() ? "未命名集合" : name.trim();
            createdAt = createdAt == null ? Instant.now().toString() : createdAt;
        }
    }

    public Optional<MediaAsset> find(String id) {
        if (id == null || !ID_PATTERN.matcher(id).matches()) {
            return Optional.empty();
        }
        return cache.computeIfAbsent(id, key -> readAsset(key));
    }

    public List<MediaAsset> list() {
        List<MediaAsset> assets = new ArrayList<>();
        try {
            for (MinioContentStore.StoredObject object : store.list(PREFIX)) {
                String name = object.key().substring(PREFIX.length());
                if (!FILE_PATTERN.matcher(name).matches()) {
                    continue;
                }
                String id = name.substring(0, name.length() - ".json".length());
                readAsset(id).ifPresent(assets::add);
            }
        } catch (RuntimeException ex) {
            log.warn("媒体元数据列表读取失败：{}", ex.getMessage());
            throw ex;
        }
        assets.sort(Comparator.comparing(
                (MediaAsset asset) -> asset.original() == null ? "" : safe(asset.original().uploadedAt())).reversed());
        return assets;
    }

    public void save(MediaAsset asset) {
        if (asset == null || asset.id() == null || !ID_PATTERN.matcher(asset.id()).matches()) {
            throw ApiException.badRequest("媒体资产 ID 不合法");
        }
        try {
            store.writeText(PREFIX + asset.id() + ".json",
                    mapper.writerWithDefaultPrettyPrinter().writeValueAsString(asset), CONTENT_TYPE);
            cache.put(asset.id(), Optional.of(asset));
        } catch (IOException ex) {
            throw new IllegalStateException("媒体元数据序列化失败：" + asset.id(), ex);
        }
    }

    public void delete(String id) {
        store.delete(PREFIX + id + ".json");
        cache.remove(id);
    }

    public List<Collection> collections() {
        Optional<String> text = store.readText(COLLECTIONS_KEY);
        if (text.isEmpty() || text.get().isBlank()) {
            return List.of();
        }
        try {
            Collection[] parsed = mapper.readValue(text.get(), Collection[].class);
            return parsed == null ? List.of() : List.of(parsed);
        } catch (IOException ex) {
            log.warn("媒体集合解析失败，按空集合处理：{}", ex.getMessage());
            return List.of();
        }
    }

    public List<Collection> saveCollections(List<Collection> collections) {
        try {
            List<Collection> next = collections == null ? List.of() : List.copyOf(collections);
            store.writeText(COLLECTIONS_KEY,
                    mapper.writerWithDefaultPrettyPrinter().writeValueAsString(next), CONTENT_TYPE);
            return next;
        } catch (IOException ex) {
            throw new IllegalStateException("媒体集合序列化失败", ex);
        }
    }

    public boolean collectionsExist() {
        return store.readText(COLLECTIONS_KEY).isPresent();
    }

    private Optional<MediaAsset> readAsset(String id) {
        return store.readText(PREFIX + id + ".json")
                .filter(text -> !text.isBlank())
                .map(text -> {
                    try {
                        return mapper.readValue(text, MediaAsset.class);
                    } catch (IOException ex) {
                        log.warn("媒体元数据解析失败，跳过 {}.json：{}", id, ex.getMessage());
                        return null;
                    }
                });
    }

    private static String safe(String value) {
        return value == null ? "" : value;
    }
}
