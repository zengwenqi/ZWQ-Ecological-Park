package com.agenthub.portal.media;

import com.agenthub.portal.common.error.ApiException;
import com.agenthub.portal.config.PortalProperties;
import com.agenthub.portal.storage.MinioContentStore;
import io.minio.BucketExistsArgs;
import io.minio.GetObjectArgs;
import io.minio.MakeBucketArgs;
import io.minio.MinioClient;
import io.minio.PutObjectArgs;
import io.minio.RemoveObjectArgs;
import io.minio.StatObjectArgs;
import io.minio.StatObjectResponse;
import java.io.BufferedOutputStream;
import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.security.MessageDigest;
import java.time.Instant;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

/**
 * 门户媒体资产服务：上传即登记元数据、生成变体，删除先进回收站，被引用时受保护。
 *
 * <p>对象存储不可用时只影响媒体功能，站点与项目数据仍可正常维护。</p>
 */
@Service
public class PortalMediaService {

    private static final Logger log = LoggerFactory.getLogger(PortalMediaService.class);
    private static final String KEY_PREFIX = "portal/";
    private static final String VARIANT_PREFIX = "portal/variants/";
    /** 分片暂存前缀，刻意放在 portal/ 之外，避免被历史文件登记扫描到 */
    private static final String CHUNK_PREFIX = "_uploads/";
    private static final long CHUNK_SIZE = 5L * 1024 * 1024;
    private static final int MAX_CHUNKS = 2000;
    /** 回收站保留时长：超过 24 小时的素材定时清理 */
    private static final long TRASH_TTL_HOURS = 24;
    private static final int MAX_KEY_LENGTH = 260;
    private static final Pattern UPLOAD_ID = Pattern.compile("^[a-f0-9]{32}$");
    private static final DateTimeFormatter MONTH = DateTimeFormatter.ofPattern("yyyy/MM");
    private static final Pattern HEX_ID = Pattern.compile("^[a-f0-9]{16,64}$");
    private static final Map<String, String> IMAGE_TYPES = Map.of(
            "image/jpeg", ".jpg",
            "image/png", ".png",
            "image/webp", ".webp",
            "image/gif", ".gif");
    private static final Map<String, String> VIDEO_TYPES = Map.of(
            "video/mp4", ".mp4",
            "video/webm", ".webm",
            "video/ogg", ".ogv",
            "video/quicktime", ".mov");
    private static final Map<String, String> CONTENT_TYPES = contentTypes();

    private final MinioClient client;
    private final String bucket;
    private final long maxImageBytes;
    private final long maxVideoBytes;
    private final MediaMetadataStore metadata;
    private final MinioContentStore contentStore;
    private final MediaVariantService variants;
    private final MediaUsageService usageService;
    private final Map<String, ChunkSession> chunkSessions = new ConcurrentHashMap<>();
    private volatile boolean bucketReady;
    private volatile boolean migrated;

    public PortalMediaService(PortalProperties properties,
                              MediaMetadataStore metadata,
                              MinioContentStore contentStore,
                              MediaVariantService variants,
                              MediaUsageService usageService) {
        PortalProperties.Media config = properties.media();
        this.client = MinioClient.builder()
                .endpoint(config.endpoint())
                .credentials(config.accessKey(), config.secretKey())
                .build();
        this.bucket = config.bucket();
        this.maxImageBytes = config.maxBytes();
        this.maxVideoBytes = config.videoMaxBytes();
        this.metadata = metadata;
        this.contentStore = contentStore;
        this.variants = variants;
        this.usageService = usageService;
    }

    public record MediaObject(InputStream stream, String contentType, long length) {
    }

    public record MediaPage(int total, int page, int size, List<MediaAsset> items) {
    }

    public record MetaPatch(String title, String alt, String caption, String credit, String license,
                            List<String> tags, String collectionId, Object focalX, Object focalY) {
    }

    public record UploadSpec(String filename, String contentType, String extension, String kind, long size) {
    }

    public record ChunkInit(String uploadId, long chunkSize, int totalChunks) {
    }

    private record ChunkSession(String id, UploadSpec spec, String collectionId, long chunkSize,
                                int totalChunks, Instant createdAt) {
    }

    public record TrashCleanup(int deleted, int skipped) {
    }

    public List<MediaAsset> all() {
        ensureMigrated();
        return metadata.list();
    }

    public MediaAsset get(String id) {
        return metadata.find(id)
                .orElseThrow(() -> new ApiException(40400, HttpStatus.NOT_FOUND, "媒体资产不存在"));
    }

    public MediaPage page(String status, String kind, String collectionId, String query, int page, int size) {
        ensureMigrated();
        String statusFilter = status == null || status.isBlank() ? MediaAsset.STATUS_ACTIVE : status.trim();
        int safePage = Math.max(1, page);
        int safeSize = Math.max(1, Math.min(120, size));
        String keyword = query == null ? "" : query.trim().toLowerCase(Locale.ROOT);

        List<MediaAsset> matched = metadata.list().stream()
                .filter(asset -> "all".equals(statusFilter) || statusFilter.equals(asset.status()))
                .filter(asset -> kind == null || kind.isBlank() || kind.equals(asset.kind()))
                .filter(asset -> matchesCollection(asset, collectionId))
                .filter(asset -> keyword.isEmpty() || matchesKeyword(asset, keyword))
                .toList();

        int from = Math.min((safePage - 1) * safeSize, matched.size());
        int to = Math.min(from + safeSize, matched.size());
        return new MediaPage(matched.size(), safePage, safeSize, matched.subList(from, to));
    }

    public MediaAsset upload(MultipartFile file, String collectionId) {
        Upload upload = prepare(file);
        ensureMigrated();
        String id = UUID.randomUUID().toString().replace("-", "");
        String key = originalKey(id, upload.extension());
        putObject(key, upload.bytes(), upload.contentType());

        List<String> warnings = new ArrayList<>();
        MediaVariantService.Analysis analysis = variants.analyze(upload.bytes(), upload.contentType());
        warnings.addAll(analysis.warnings());
        List<MediaAsset.Variant> generated = writeVariants(id, analysis);

        MediaAsset asset = new MediaAsset(id, MediaAsset.STATUS_ACTIVE, upload.kind(),
                new MediaAsset.Original(key, upload.filename(), upload.contentType(), upload.bytes().length,
                        analysis.width(), analysis.height(), sha256(upload.bytes()),
                        Instant.now().toString(), "admin", "upload"),
                new MediaAsset.Meta(prettyName(upload.filename()), "", null, null, null,
                        List.of(), blankToNull(collectionId), null, analysis.dominant(), null),
                generated, null, warnings);
        metadata.save(asset);
        log.info("媒体已上传：{}（{}，{} 字节，变体 {} 个）", id, upload.filename(), upload.bytes().length, generated.size());
        return asset;
    }

    public MediaAsset replace(String id, MultipartFile file) {
        MediaAsset current = get(id);
        Upload upload = prepare(file);
        deleteVariants(current);

        String key = originalKey(id, upload.extension());
        putObject(key, upload.bytes(), upload.contentType());
        MediaVariantService.Analysis analysis = variants.analyze(upload.bytes(), upload.contentType());
        List<MediaAsset.Variant> generated = writeVariants(id, analysis);

        List<String> warnings = new ArrayList<>(analysis.warnings());
        if (!key.equals(current.original().key())) {
            removeObjectQuietly(current.original().key());
        }
        String title = current.meta().title() == null || current.meta().title().isBlank()
                ? prettyName(upload.filename()) : current.meta().title();
        MediaAsset.Meta nextMeta = new MediaAsset.Meta(title, current.meta().alt(), current.meta().caption(),
                current.meta().credit(), current.meta().license(), current.meta().tags(),
                current.meta().collectionId(), current.meta().focal(), analysis.dominant(), null);
        MediaAsset next = new MediaAsset(id, MediaAsset.STATUS_ACTIVE, upload.kind(),
                new MediaAsset.Original(key, upload.filename(), upload.contentType(), upload.bytes().length,
                        analysis.width(), analysis.height(), sha256(upload.bytes()),
                        Instant.now().toString(), "admin", "replace"),
                nextMeta, generated, current.video(), warnings);
        metadata.save(next);
        log.info("媒体已替换：{} → {}", id, upload.filename());
        return next;
    }

    /** 初始化分片上传会话：先校验类型与大小，避免大文件传完才失败 */
    public ChunkInit initChunkedUpload(String filename, String contentType, long size, String collectionId) {
        UploadSpec spec = spec(filename, contentType, size);
        long chunkSize = Math.min(CHUNK_SIZE, spec.size());
        int totalChunks = (int) ((spec.size() + chunkSize - 1) / chunkSize);
        if (totalChunks > MAX_CHUNKS) {
            throw ApiException.badRequest("文件分片过多，请压缩后再上传");
        }
        cleanupSessions();
        String uploadId = UUID.randomUUID().toString().replace("-", "");
        chunkSessions.put(uploadId, new ChunkSession(uploadId, spec, blankToNull(collectionId),
                chunkSize, totalChunks, Instant.now()));
        return new ChunkInit(uploadId, chunkSize, totalChunks);
    }

    public void saveChunk(String uploadId, int index, MultipartFile chunk) {
        ChunkSession session = session(uploadId);
        if (index < 0 || index >= session.totalChunks()) {
            throw ApiException.badRequest("分片序号无效");
        }
        if (chunk == null || chunk.isEmpty()) {
            throw ApiException.badRequest("分片内容为空");
        }
        if (chunk.getSize() != expectedChunkSize(session, index)) {
            throw ApiException.badRequest("分片大小不匹配，请重新上传该分片");
        }
        byte[] bytes;
        try {
            bytes = chunk.getBytes();
        } catch (Exception ex) {
            throw new ApiException(50001, HttpStatus.INTERNAL_SERVER_ERROR, "读取分片失败，请重试");
        }
        putObject(chunkKey(session.id(), index), bytes, "application/octet-stream");
    }

    public MediaAsset completeChunkedUpload(String uploadId) {
        ChunkSession session = session(uploadId);
        File temp = mergeChunks(session);
        try {
            return persistMerged(session, temp);
        } finally {
            if (!temp.delete()) {
                temp.deleteOnExit();
            }
            for (int index = 0; index < session.totalChunks(); index += 1) {
                removeObjectQuietly(chunkKey(session.id(), index));
            }
            chunkSessions.remove(uploadId);
        }
    }

    public void abortChunkedUpload(String uploadId) {
        ChunkSession session = chunkSessions.remove(uploadId);
        if (session == null) {
            return;
        }
        for (int index = 0; index < session.totalChunks(); index += 1) {
            removeObjectQuietly(chunkKey(session.id(), index));
        }
    }

    public MediaAsset update(String id, MetaPatch patch) {
        MediaAsset current = get(id);
        MediaAsset.Meta meta = current.meta();
        String title = trimTo(patch.title(), meta.title(), 120);
        String alt = trimTo(patch.alt(), meta.alt(), 300);
        String caption = trimToNull(patch.caption(), meta.caption(), 300);
        String credit = trimToNull(patch.credit(), meta.credit(), 120);
        String license = trimToNull(patch.license(), meta.license(), 60);
        List<String> tags = patch.tags() == null ? meta.tags() : patch.tags().stream()
                .filter(tag -> tag != null && !tag.isBlank())
                .map(String::trim)
                .distinct()
                .limit(12)
                .toList();
        String collectionId = patch.collectionId() == null ? meta.collectionId() : blankToNull(patch.collectionId());

        MediaRefFocal focal = focalOf(patch, meta);
        MediaAsset.Meta next = new MediaAsset.Meta(title, alt, caption, credit, license, tags,
                collectionId, focal == null ? null : focal.focal(), meta.dominant(), meta.blurhash());
        MediaAsset saved = current.withMeta(next);
        metadata.save(saved);
        return saved;
    }

    /** 移入回收站；被内容引用时必须先替换或移除引用 */
    public void trash(String id, boolean force) {
        MediaAsset asset = get(id);
        List<MediaUsageService.Usage> usages = usageService.usage(id);
        if (!force && !usages.isEmpty()) {
            String where = usages.stream().limit(3)
                    .map(usage -> usage.label() + " / " + usage.path())
                    .reduce((left, right) -> left + "、" + right)
                    .orElse("内容");
            throw new ApiException(40901, HttpStatus.CONFLICT,
                    "该素材正被 " + usages.size() + " 处内容使用（" + where + "），请先替换或移除引用");
        }
        metadata.save(asset.withStatus(MediaAsset.STATUS_TRASHED));
    }

    public void restore(String id) {
        MediaAsset asset = get(id);
        metadata.save(asset.withStatus(MediaAsset.STATUS_ACTIVE));
    }

    public void purge(String id) {
        MediaAsset asset = get(id);
        if (!asset.trashed()) {
            throw ApiException.badRequest("只有回收站中的素材才能彻底删除");
        }
        List<MediaUsageService.Usage> usages = usageService.usage(id);
        if (!usages.isEmpty()) {
            throw new ApiException(40901, HttpStatus.CONFLICT,
                    "该素材仍被 " + usages.size() + " 处内容引用，不能彻底删除");
        }
        purgeFiles(asset);
        log.info("媒体已彻底删除：{}", id);
    }

    /** 清空回收站：仍被内容引用的素材跳过并计入 skipped */
    public TrashCleanup emptyTrash() {
        ensureMigrated();
        int deleted = 0;
        int skipped = 0;
        for (MediaAsset asset : metadata.list()) {
            if (!asset.trashed()) {
                continue;
            }
            if (!usageService.usage(asset.id()).isEmpty()) {
                skipped += 1;
                continue;
            }
            purgeFiles(asset);
            deleted += 1;
        }
        if (deleted > 0) {
            log.info("回收站已清空：删除 {} 个素材，跳过 {} 个被引用素材", deleted, skipped);
        }
        return new TrashCleanup(deleted, skipped);
    }

    /** 定时任务调用：清理进入回收站超过 24 小时的素材，返回删除数量 */
    public int purgeExpiredTrash() {
        ensureMigrated();
        Instant cutoff = Instant.now().minus(TRASH_TTL_HOURS, ChronoUnit.HOURS);
        int deleted = 0;
        for (MediaAsset asset : metadata.list()) {
            if (!asset.trashed() || asset.trashedAt() == null) {
                continue;
            }
            Instant trashedAt;
            try {
                trashedAt = Instant.parse(asset.trashedAt());
            } catch (Exception ex) {
                continue;
            }
            if (trashedAt.isAfter(cutoff) || !usageService.usage(asset.id()).isEmpty()) {
                continue;
            }
            purgeFiles(asset);
            deleted += 1;
        }
        if (deleted > 0) {
            log.info("回收站自动清理：{} 个素材已超过 {} 小时", deleted, TRASH_TTL_HOURS);
        }
        return deleted;
    }

    private void purgeFiles(MediaAsset asset) {
        deleteVariants(asset);
        if (asset.original() != null) {
            removeObjectQuietly(asset.original().key());
        }
        metadata.delete(asset.id());
    }

    public List<MediaUsageService.Usage> usage(String id) {
        return usageService.usage(id);
    }

    public List<MediaMetadataStore.Collection> collections() {
        return metadata.collections().stream()
                .sorted(Comparator.comparingInt(MediaMetadataStore.Collection::order))
                .toList();
    }

    public MediaMetadataStore.Collection createCollection(String name) {
        String value = requireName(name);
        List<MediaMetadataStore.Collection> current = new ArrayList<>(metadata.collections());
        boolean exists = current.stream().anyMatch(item -> item.name().equals(value));
        if (exists) {
            throw ApiException.badRequest("集合已存在：" + value);
        }
        int order = current.stream().mapToInt(MediaMetadataStore.Collection::order).max().orElse(0) + 10;
        MediaMetadataStore.Collection created = new MediaMetadataStore.Collection(
                "c" + UUID.randomUUID().toString().replace("-", "").substring(0, 10),
                value, order, Instant.now().toString());
        current.add(created);
        metadata.saveCollections(current);
        return created;
    }

    public MediaMetadataStore.Collection renameCollection(String id, String name) {
        String value = requireName(name);
        List<MediaMetadataStore.Collection> current = new ArrayList<>(metadata.collections());
        for (int index = 0; index < current.size(); index += 1) {
            if (current.get(index).id().equals(id)) {
                MediaMetadataStore.Collection next = new MediaMetadataStore.Collection(
                        id, value, current.get(index).order(), current.get(index).createdAt());
                current.set(index, next);
                metadata.saveCollections(current);
                return next;
            }
        }
        throw new ApiException(40400, HttpStatus.NOT_FOUND, "集合不存在");
    }

    public void deleteCollection(String id) {
        List<MediaMetadataStore.Collection> next = metadata.collections().stream()
                .filter(item -> !item.id().equals(id))
                .toList();
        metadata.saveCollections(next);
        for (MediaAsset asset : metadata.list()) {
            if (id.equals(asset.meta().collectionId())) {
                metadata.save(asset.withMeta(new MediaAsset.Meta(asset.meta().title(), asset.meta().alt(),
                        asset.meta().caption(), asset.meta().credit(), asset.meta().license(),
                        asset.meta().tags(), null, asset.meta().focal(), asset.meta().dominant(),
                        asset.meta().blurhash())));
            }
        }
    }

    public MediaObject open(String rawKey) {
        String key = normalizeKey(rawKey);
        try {
            StatObjectResponse stat = client.statObject(StatObjectArgs.builder()
                    .bucket(bucket).object(key).build());
            InputStream stream = client.getObject(GetObjectArgs.builder()
                    .bucket(bucket).object(key).build());
            return new MediaObject(stream, contentTypeOf(key), stat.size());
        } catch (Exception ex) {
            log.warn("MinIO 读取失败 bucket={} key={}", bucket, key, ex);
            throw notFoundOrUnavailable(ex);
        }
    }

    public MediaObject openRange(String rawKey, long offset, long length) {
        String key = normalizeKey(rawKey);
        try {
            StatObjectResponse stat = client.statObject(StatObjectArgs.builder()
                    .bucket(bucket).object(key).build());
            long start = Math.max(0, Math.min(offset, stat.size() - 1));
            long end = Math.min(stat.size() - 1, start + length - 1);
            InputStream stream = client.getObject(GetObjectArgs.builder()
                    .bucket(bucket).object(key)
                    .offset(start).length(end - start + 1)
                    .build());
            return new MediaObject(stream, contentTypeOf(key), end - start + 1);
        } catch (Exception ex) {
            log.warn("MinIO 分段读取失败 bucket={} key={}", bucket, key, ex);
            throw notFoundOrUnavailable(ex);
        }
    }

    public long size(String rawKey) {
        String key = normalizeKey(rawKey);
        try {
            return client.statObject(StatObjectArgs.builder()
                    .bucket(bucket).object(key).build()).size();
        } catch (Exception ex) {
            throw notFoundOrUnavailable(ex);
        }
    }

    // ---------------------------------------------------------------- 内部实现

    private record Upload(String filename, String contentType, String extension, String kind, byte[] bytes) {
    }

    private record MediaRefFocal(Double x, Double y) {
        com.agenthub.portal.content.MediaRef.Focal focal() {
            return new com.agenthub.portal.content.MediaRef.Focal(x, y);
        }
    }

    private Upload prepare(MultipartFile file) {
        if (file == null || file.isEmpty()) {
            throw ApiException.badRequest("请选择要上传的文件");
        }
        UploadSpec spec = spec(file.getOriginalFilename(), file.getContentType(), file.getSize());
        try {
            return new Upload(spec.filename(), spec.contentType(), spec.extension(), spec.kind(), file.getBytes());
        } catch (Exception ex) {
            throw new ApiException(50001, HttpStatus.INTERNAL_SERVER_ERROR, "读取上传文件失败，请重试");
        }
    }

    /** 校验文件名、类型与大小；类型缺失时按扩展名兜底 */
    private UploadSpec spec(String rawFilename, String rawContentType, long size) {
        if (size <= 0) {
            throw ApiException.badRequest("请选择要上传的文件");
        }
        String contentType = resolveContentType(rawContentType, rawFilename);
        String extension = IMAGE_TYPES.get(contentType);
        String kind = "image";
        long limit = maxImageBytes;
        if (extension == null) {
            extension = VIDEO_TYPES.get(contentType);
            kind = "video";
            limit = maxVideoBytes;
        }
        if (extension == null) {
            throw ApiException.badRequest("只支持 JPG、PNG、WebP、GIF 图片与 MP4、WebM、OGV、MOV 视频");
        }
        if (size > limit) {
            throw ApiException.badRequest(("video".equals(kind) ? "视频" : "图片") + "过大，单个不能超过 "
                    + (limit / 1024 / 1024) + "MB");
        }
        String filename = rawFilename == null || rawFilename.isBlank()
                ? "未命名" + extension : rawFilename;
        return new UploadSpec(filename, contentType, extension, kind, size);
    }

    private String resolveContentType(String rawContentType, String filename) {
        String contentType = normalizeType(rawContentType);
        if (IMAGE_TYPES.containsKey(contentType) || VIDEO_TYPES.containsKey(contentType)) {
            return contentType;
        }
        String name = filename == null ? "" : filename.toLowerCase(Locale.ROOT);
        for (Map.Entry<String, String> entry : CONTENT_TYPES.entrySet()) {
            if (name.endsWith(entry.getKey())) {
                return entry.getValue();
            }
        }
        return contentType;
    }

    private ChunkSession session(String uploadId) {
        if (uploadId == null || !UPLOAD_ID.matcher(uploadId).matches()) {
            throw new ApiException(40400, HttpStatus.NOT_FOUND, "上传会话不存在");
        }
        ChunkSession session = chunkSessions.get(uploadId);
        if (session == null) {
            throw new ApiException(40400, HttpStatus.NOT_FOUND, "上传会话已失效，请重新上传");
        }
        return session;
    }

    private long expectedChunkSize(ChunkSession session, int index) {
        if (index == session.totalChunks() - 1) {
            return session.spec().size() - session.chunkSize() * (session.totalChunks() - 1L);
        }
        return session.chunkSize();
    }

    private String chunkKey(String uploadId, int index) {
        return CHUNK_PREFIX + uploadId + "/" + String.format("%05d", index) + ".part";
    }

    /** 把全部分片按序拼进临时文件，逐个校验大小，避免半截文件落库 */
    private File mergeChunks(ChunkSession session) {
        File temp;
        try {
            temp = File.createTempFile("agenthub-chunk-", ".part");
        } catch (IOException ex) {
            throw new ApiException(50001, HttpStatus.INTERNAL_SERVER_ERROR, "创建临时文件失败，请重试");
        }
        try (OutputStream out = new BufferedOutputStream(new FileOutputStream(temp))) {
            for (int index = 0; index < session.totalChunks(); index += 1) {
                String key = chunkKey(session.id(), index);
                StatObjectResponse stat;
                try {
                    stat = client.statObject(StatObjectArgs.builder().bucket(bucket).object(key).build());
                } catch (Exception ex) {
                    throw new ApiException(40902, HttpStatus.CONFLICT,
                            "缺少第 " + (index + 1) + " 个分片，请重新上传");
                }
                if (stat.size() != expectedChunkSize(session, index)) {
                    throw new ApiException(40902, HttpStatus.CONFLICT,
                            "第 " + (index + 1) + " 个分片不完整，请重新上传");
                }
                try (InputStream source = client.getObject(GetObjectArgs.builder()
                        .bucket(bucket).object(key).build())) {
                    source.transferTo(out);
                }
            }
        } catch (ApiException ex) {
            temp.delete();
            throw ex;
        } catch (Exception ex) {
            temp.delete();
            log.warn("分片合并失败 uploadId={}", session.id(), ex);
            throw new ApiException(50001, HttpStatus.INTERNAL_SERVER_ERROR, "合并分片失败，请重试");
        }
        if (temp.length() != session.spec().size()) {
            temp.delete();
            throw new ApiException(40902, HttpStatus.CONFLICT, "合并后的文件大小校验失败，请重新上传");
        }
        return temp;
    }

    /** 图片读进内存走变体生成，视频直接流式落库，避免大文件撑爆内存 */
    private MediaAsset persistMerged(ChunkSession session, File temp) {
        UploadSpec spec = session.spec();
        ensureMigrated();
        String id = UUID.randomUUID().toString().replace("-", "");
        String key = originalKey(id, spec.extension());
        byte[] imageBytes = null;
        if ("image".equals(spec.kind())) {
            try {
                imageBytes = Files.readAllBytes(temp.toPath());
            } catch (IOException ex) {
                throw new ApiException(50001, HttpStatus.INTERNAL_SERVER_ERROR, "读取上传文件失败，请重试");
            }
            putObject(key, imageBytes, spec.contentType());
        } else {
            putObjectStream(key, temp, spec.contentType());
        }

        MediaVariantService.Analysis analysis = imageBytes == null
                ? MediaVariantService.Analysis.empty("该格式不生成缩放变体，前台将直接使用原图")
                : variants.analyze(imageBytes, spec.contentType());
        List<MediaAsset.Variant> generated = writeVariants(id, analysis);
        String hash = imageBytes == null ? sha256(temp) : sha256(imageBytes);

        MediaAsset asset = new MediaAsset(id, MediaAsset.STATUS_ACTIVE, spec.kind(),
                new MediaAsset.Original(key, spec.filename(), spec.contentType(), spec.size(),
                        analysis.width(), analysis.height(), hash, Instant.now().toString(), "admin", "upload"),
                new MediaAsset.Meta(prettyName(spec.filename()), "", null, null, null, List.of(),
                        session.collectionId(), null, analysis.dominant(), null),
                generated, null, new ArrayList<>(analysis.warnings()));
        metadata.save(asset);
        log.info("媒体分片上传完成：{}（{}，{} 字节，{} 片，变体 {} 个）", id, spec.filename(),
                spec.size(), session.totalChunks(), generated.size());
        return asset;
    }

    private void putObjectStream(String key, File file, String contentType) {
        ensureBucket();
        try (InputStream source = new FileInputStream(file)) {
            client.putObject(PutObjectArgs.builder()
                    .bucket(bucket)
                    .object(key)
                    .stream(source, file.length(), -1)
                    .contentType(contentType)
                    .build());
        } catch (Exception ex) {
            log.warn("MinIO 写入失败 bucket={} key={}", bucket, key, ex);
            throw storageUnavailable();
        }
    }

    private void cleanupSessions() {
        Instant cutoff = Instant.now().minus(24, ChronoUnit.HOURS);
        chunkSessions.values().removeIf(session -> {
            if (session.createdAt().isAfter(cutoff)) {
                return false;
            }
            for (int index = 0; index < session.totalChunks(); index += 1) {
                removeObjectQuietly(chunkKey(session.id(), index));
            }
            return true;
        });
    }

    private List<MediaAsset.Variant> writeVariants(String id, MediaVariantService.Analysis analysis) {
        List<MediaAsset.Variant> saved = new ArrayList<>();
        for (MediaVariantService.Generated generated : analysis.variants()) {
            String key = VARIANT_PREFIX + id + "/" + generated.preset() + "." + generated.format();
            try {
                putObject(key, generated.bytes(), "image/" + ("jpg".equals(generated.format()) ? "jpeg" : "png"));
                saved.add(new MediaAsset.Variant(generated.preset(), key, generated.width(), generated.height(),
                        generated.format(), generated.bytes().length));
            } catch (RuntimeException ex) {
                log.warn("变体写入失败 id={} preset={}：{}", id, generated.preset(), ex.getMessage());
            }
        }
        return saved;
    }

    private void deleteVariants(MediaAsset asset) {
        if (asset.variants() == null) {
            return;
        }
        for (MediaAsset.Variant variant : asset.variants()) {
            removeObjectQuietly(variant.key());
        }
    }

    private void putObject(String key, byte[] bytes, String contentType) {
        ensureBucket();
        try (InputStream source = new ByteArrayInputStream(bytes)) {
            client.putObject(PutObjectArgs.builder()
                    .bucket(bucket)
                    .object(key)
                    .stream(source, bytes.length, -1)
                    .contentType(contentType)
                    .build());
        } catch (Exception ex) {
            log.warn("MinIO 写入失败 bucket={} key={}", bucket, key, ex);
            throw storageUnavailable();
        }
    }

    private void removeObjectQuietly(String key) {
        try {
            client.removeObject(RemoveObjectArgs.builder().bucket(bucket).object(key).build());
        } catch (Exception ex) {
            log.warn("MinIO 删除失败 bucket={} key={}", bucket, key, ex);
        }
    }

    /** 首次启用资产模型时，把历史上传目录里的原图补登记成资产 */
    private void ensureMigrated() {
        if (migrated) {
            return;
        }
        synchronized (this) {
            if (migrated) {
                return;
            }
            try {
                Set<String> known = new HashSet<>();
                for (MediaAsset asset : metadata.list()) {
                    known.add(asset.id());
                }
                for (MinioContentStore.StoredObject object : contentStore.list(KEY_PREFIX)) {
                    String key = object.key();
                    if (key.startsWith(VARIANT_PREFIX)) {
                        continue;
                    }
                    String filename = key.substring(key.lastIndexOf('/') + 1);
                    int dot = filename.lastIndexOf('.');
                    String base = dot < 0 ? filename : filename.substring(0, dot);
                    String id = HEX_ID.matcher(base).matches() ? base : sha256(key.getBytes()).substring(0, 32);
                    if (known.contains(id)) {
                        continue;
                    }
                    String contentType = contentTypeOf(key);
                    String kind = contentType.startsWith("video/") ? "video" : "image";
                    MediaAsset asset = new MediaAsset(id, MediaAsset.STATUS_ACTIVE, kind,
                            new MediaAsset.Original(key, filename, contentType, object.size(), null, null,
                                    sha256(key.getBytes()), object.lastModified().toString(), "import", "scan"),
                            new MediaAsset.Meta(prettyName(filename), "", null, null, null, List.of(),
                                    null, null, null, null),
                            List.of(), null, List.of("历史文件自动登记，未生成缩放变体"));
                    metadata.save(asset);
                    known.add(id);
                }
            } catch (RuntimeException ex) {
                log.warn("历史媒体登记失败：{}", ex.getMessage());
            }
            migrated = true;
        }
    }

    private String originalKey(String id, String extension) {
        return KEY_PREFIX + LocalDate.now().format(MONTH) + "/" + id + extension;
    }

    private boolean matchesCollection(MediaAsset asset, String collectionId) {
        if (collectionId == null || collectionId.isBlank()) {
            return true;
        }
        String current = asset.meta().collectionId();
        if ("none".equals(collectionId)) {
            return current == null || current.isBlank();
        }
        return collectionId.equals(current);
    }

    private boolean matchesKeyword(MediaAsset asset, String keyword) {
        List<String> haystack = new ArrayList<>();
        haystack.add(asset.meta().title());
        haystack.add(asset.meta().alt());
        haystack.add(asset.meta().caption());
        haystack.add(asset.meta().credit());
        haystack.addAll(asset.meta().tags());
        if (asset.original() != null) {
            haystack.add(asset.original().filename());
            haystack.add(asset.original().key());
        }
        return haystack.stream()
                .filter(value -> value != null)
                .anyMatch(value -> value.toLowerCase(Locale.ROOT).contains(keyword));
    }

    private void ensureBucket() {
        if (bucketReady) {
            return;
        }
        synchronized (this) {
            if (bucketReady) {
                return;
            }
            try {
                if (!client.bucketExists(BucketExistsArgs.builder().bucket(bucket).build())) {
                    client.makeBucket(MakeBucketArgs.builder().bucket(bucket).build());
                    log.info("MinIO 存储桶已创建 bucket={}", bucket);
                }
                bucketReady = true;
            } catch (Exception ex) {
                log.warn("MinIO 存储桶初始化失败 bucket={}", bucket, ex);
                throw storageUnavailable();
            }
        }
    }

    /** 只允许读写本服务的媒体前缀，阻断路径穿越 */
    private String normalizeKey(String rawKey) {
        String key = rawKey == null ? "" : rawKey.replace('\\', '/').trim();
        while (key.startsWith("/")) {
            key = key.substring(1);
        }
        if (key.isEmpty() || key.length() > MAX_KEY_LENGTH
                || !key.startsWith(KEY_PREFIX) || key.contains("..")) {
            throw ApiException.badRequest("媒体地址无效");
        }
        return key;
    }

    private String contentTypeOf(String key) {
        int dot = key.lastIndexOf('.');
        String extension = dot < 0 ? "" : key.substring(dot).toLowerCase(Locale.ROOT);
        return CONTENT_TYPES.getOrDefault(extension, "application/octet-stream");
    }

    private String normalizeType(String contentType) {
        if (contentType == null) {
            return "";
        }
        int semicolon = contentType.indexOf(';');
        String value = semicolon >= 0 ? contentType.substring(0, semicolon) : contentType;
        return value.trim().toLowerCase(Locale.ROOT);
    }

    private String sha256(byte[] bytes) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(bytes);
            StringBuilder builder = new StringBuilder(hash.length * 2);
            for (byte value : hash) {
                builder.append(String.format("%02x", value));
            }
            return builder.toString();
        } catch (Exception ex) {
            return null;
        }
    }

    private String sha256(File file) {
        try (InputStream source = new FileInputStream(file)) {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] buffer = new byte[8192];
            int read;
            while ((read = source.read(buffer)) != -1) {
                digest.update(buffer, 0, read);
            }
            byte[] hash = digest.digest();
            StringBuilder builder = new StringBuilder(hash.length * 2);
            for (byte value : hash) {
                builder.append(String.format("%02x", value));
            }
            return builder.toString();
        } catch (Exception ex) {
            return null;
        }
    }

    private String prettyName(String filename) {
        if (filename == null || filename.isBlank()) {
            return "未命名素材";
        }
        int dot = filename.lastIndexOf('.');
        String base = dot > 0 ? filename.substring(0, dot) : filename;
        String pretty = base.replace('-', ' ').replace('_', ' ').trim();
        return pretty.length() > 80 ? pretty.substring(0, 80) : pretty;
    }

    private String requireName(String name) {
        String value = name == null ? "" : name.trim();
        if (value.isEmpty()) {
            throw ApiException.badRequest("集合名称不能为空");
        }
        if (value.length() > 30) {
            throw ApiException.badRequest("集合名称最多 30 个字符");
        }
        return value;
    }

    private String trimTo(String next, String fallback, int max) {
        String value = next == null ? fallback : next.trim();
        if (value == null) {
            return "";
        }
        return value.length() > max ? value.substring(0, max) : value;
    }

    private String trimToNull(String next, String fallback, int max) {
        String value = next == null ? fallback : next.trim();
        return value == null || value.isEmpty() ? null : (value.length() > max ? value.substring(0, max) : value);
    }

    private MediaRefFocal focalOf(MetaPatch patch, MediaAsset.Meta meta) {
        Double x = toDouble(patch.focalX());
        Double y = toDouble(patch.focalY());
        if (x == null && y == null) {
            return meta.focal() == null ? null : new MediaRefFocal(meta.focal().x(), meta.focal().y());
        }
        return new MediaRefFocal(x == null ? 0.5 : x, y == null ? 0.5 : y);
    }

    private Double toDouble(Object value) {
        if (value instanceof Number number) {
            return Math.max(0, Math.min(1, number.doubleValue()));
        }
        return null;
    }

    private String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    private ApiException storageUnavailable() {
        return ApiException.serviceUnavailable(50311, "媒体服务暂时不可用，请确认 MinIO 已启动");
    }

    private ApiException notFoundOrUnavailable(Exception ex) {
        String message = ex.getMessage() == null ? "" : ex.getMessage();
        if (message.contains("NoSuchKey") || message.contains("NoSuchBucket")) {
            return new ApiException(40400, HttpStatus.NOT_FOUND, "媒体文件不存在");
        }
        return storageUnavailable();
    }

    private static Map<String, String> contentTypes() {
        Map<String, String> types = new java.util.HashMap<>();
        IMAGE_TYPES.keySet().forEach(type -> types.put(IMAGE_TYPES.get(type), type));
        VIDEO_TYPES.keySet().forEach(type -> types.put(VIDEO_TYPES.get(type), type));
        return Map.copyOf(types);
    }
}
