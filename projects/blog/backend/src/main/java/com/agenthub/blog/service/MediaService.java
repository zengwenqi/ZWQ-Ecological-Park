package com.agenthub.blog.service;

import com.agenthub.blog.common.error.ServiceUnavailableException;
import com.agenthub.blog.common.rate.RateLimiter;
import io.minio.BucketExistsArgs;
import io.minio.GetObjectArgs;
import io.minio.MakeBucketArgs;
import io.minio.MinioClient;
import io.minio.PutObjectArgs;
import io.minio.RemoveObjectArgs;
import io.minio.StatObjectArgs;
import io.minio.StatObjectResponse;
import io.minio.errors.ErrorResponseException;
import java.io.InputStream;
import java.time.Duration;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

/**
 * 动态配图存储：写入 MinIO 独立桶，对外经 {@code /blog/v1/media/**} 代理读取，
 * 不直接暴露对象存储端口，也不要求桶公开读。
 */
@Service
public class MediaService {

    private static final Logger log = LoggerFactory.getLogger(MediaService.class);
    /** 只接受浏览器常见位图，类型即扩展名白名单 */
    private static final Map<String, String> ALLOWED_TYPES = Map.of(
            "image/jpeg", ".jpg",
            "image/png", ".png",
            "image/webp", ".webp",
            "image/gif", ".gif");
    /** 管理端曲库可接受的音频类型 */
    private static final Map<String, String> AUDIO_TYPES = Map.of(
            "audio/mpeg", ".mp3",
            "audio/mp3", ".mp3",
            "audio/mp4", ".m4a",
            "audio/x-m4a", ".m4a",
            "audio/aac", ".aac",
            "audio/ogg", ".ogg",
            "audio/wav", ".wav",
            "audio/x-wav", ".wav",
            "audio/flac", ".flac",
            "audio/webm", ".webm");
    /** 站内背景可接受的视频类型（浏览器可播放、可静音自动循环） */
    private static final Map<String, String> VIDEO_TYPES = Map.of(
            "video/mp4", ".mp4",
            "video/webm", ".webm",
            "video/ogg", ".ogv",
            "video/quicktime", ".mov");
    /** 扩展名反查 MIME，供媒体代理输出 */
    private static final Map<String, String> CONTENT_TYPES = mergeTypes();
    private static final String KEY_PREFIX = "moments/";
    private static final String AUDIO_KEY_PREFIX = "music/";
    /** 音乐封面：与音频同桶，独立前缀便于区分 */
    private static final String COVER_KEY_PREFIX = "covers/";
    /** 站内背景：图片与视频同桶，独立前缀便于区分 */
    private static final String WALLPAPER_KEY_PREFIX = "wallpapers/";
    /** 食记打卡：图片与视频同桶，独立前缀便于区分 */
    private static final String FOOD_KEY_PREFIX = "food/";
    /** 文章配图/配视频：图文投稿用，独立前缀便于区分 */
    private static final String ARTICLE_KEY_PREFIX = "articles/";
    private static final DateTimeFormatter MONTH = DateTimeFormatter.ofPattern("yyyy/MM");
    private static final Duration VISITOR_WINDOW = Duration.ofMinutes(1);
    private static final Duration IP_WINDOW = Duration.ofMinutes(1);
    private static final int VISITOR_LIMIT = 10;
    private static final int IP_LIMIT = 20;
    private static final long MAX_KEY_LENGTH = 200;

    private final MinioClient client;
    private final String bucket;
    private final String publicBase;
    private final long maxBytes;
    private final long audioMaxBytes;
    private final long videoMaxBytes;
    private final RateLimiter rateLimiter;
    private volatile boolean bucketReady;

    public MediaService(@Value("${blog.media.endpoint}") String endpoint,
                        @Value("${blog.media.access-key}") String accessKey,
                        @Value("${blog.media.secret-key}") String secretKey,
                        @Value("${blog.media.bucket}") String bucket,
                        @Value("${blog.media.public-base}") String publicBase,
                        @Value("${blog.media.max-bytes}") long maxBytes,
                        @Value("${blog.media.audio-max-bytes:20971520}") long audioMaxBytes,
                        @Value("${blog.media.video-max-bytes:52428800}") long videoMaxBytes,
                        RateLimiter rateLimiter) {
        this.client = MinioClient.builder()
                .endpoint(endpoint)
                .credentials(accessKey, secretKey)
                .build();
        this.bucket = bucket;
        this.publicBase = publicBase.endsWith("/") ? publicBase.substring(0, publicBase.length() - 1) : publicBase;
        this.maxBytes = maxBytes;
        this.audioMaxBytes = audioMaxBytes;
        this.videoMaxBytes = videoMaxBytes;
        this.rateLimiter = rateLimiter;
    }

    /** 保存图片并返回可直接访问的绝对地址 */
    public String upload(MultipartFile file, String visitorId, String ip) {
        String visitor = requireVisitor(visitorId);
        if (file == null || file.isEmpty()) {
            throw new IllegalArgumentException("请选择要上传的图片");
        }
        if (file.getSize() > maxBytes) {
            throw new IllegalArgumentException("图片过大，单张不能超过 " + (maxBytes / 1024 / 1024) + "MB");
        }
        String contentType = normalizeType(file.getContentType());
        String extension = ALLOWED_TYPES.get(contentType);
        if (extension == null) {
            throw new IllegalArgumentException("只支持 JPG、PNG、WebP、GIF 图片");
        }
        String message = "传图太频繁啦，歇一会儿再传";
        rateLimiter.check("upload", "visitor", visitor, VISITOR_LIMIT, VISITOR_WINDOW, message);
        rateLimiter.check("upload", "ip", ip, IP_LIMIT, IP_WINDOW, message);

        String key = KEY_PREFIX + LocalDate.now().format(MONTH) + "/"
                + UUID.randomUUID().toString().replace("-", "") + extension;
        ensureBucket();
        try (InputStream source = file.getInputStream()) {
            client.putObject(PutObjectArgs.builder()
                    .bucket(bucket)
                    .object(key)
                    .stream(source, file.getSize(), -1)
                    .contentType(contentType)
                    .build());
        } catch (Exception ex) {
            log.warn("MinIO 写入失败 bucket={} key={}", bucket, key, ex);
            throw new ServiceUnavailableException("图片存储暂时不可用，请稍后重试");
        }
        return urlFor(key);
    }

    /** 保存音频并返回对象信息，由曲库服务落库 */
    public StoredObject uploadAudio(MultipartFile file) {
        if (file == null || file.isEmpty()) {
            throw new IllegalArgumentException("请选择音频文件");
        }
        if (file.getSize() > audioMaxBytes) {
            throw new IllegalArgumentException("音频过大，单个不能超过 " + (audioMaxBytes / 1024 / 1024) + "MB");
        }
        String contentType = normalizeType(file.getContentType());
        String extension = AUDIO_TYPES.get(contentType);
        if (extension == null) {
            throw new IllegalArgumentException("只支持 MP3、M4A、AAC、OGG、WAV、FLAC 音频");
        }
        String key = AUDIO_KEY_PREFIX + LocalDate.now().format(MONTH) + "/"
                + UUID.randomUUID().toString().replace("-", "") + extension;
        ensureBucket();
        try (InputStream source = file.getInputStream()) {
            client.putObject(PutObjectArgs.builder()
                    .bucket(bucket)
                    .object(key)
                    .stream(source, file.getSize(), -1)
                    .contentType(contentType)
                    .build());
        } catch (Exception ex) {
            log.warn("MinIO 写入失败 bucket={} key={}", bucket, key, ex);
            throw new ServiceUnavailableException("音频存储暂时不可用，请稍后重试");
        }
        return new StoredObject(key, contentType, file.getSize());
    }

    /** 保存音乐封面并返回对象信息，由曲库服务落库 */
    public StoredObject uploadCover(MultipartFile file) {
        if (file == null || file.isEmpty()) {
            throw new IllegalArgumentException("请选择封面图片");
        }
        if (file.getSize() > maxBytes) {
            throw new IllegalArgumentException("封面过大，单张不能超过 " + (maxBytes / 1024 / 1024) + "MB");
        }
        String contentType = normalizeType(file.getContentType());
        String extension = ALLOWED_TYPES.get(contentType);
        if (extension == null) {
            throw new IllegalArgumentException("封面只支持 JPG、PNG、WebP、GIF 图片");
        }
        String key = COVER_KEY_PREFIX + LocalDate.now().format(MONTH) + "/"
                + UUID.randomUUID().toString().replace("-", "") + extension;
        ensureBucket();
        try (InputStream source = file.getInputStream()) {
            client.putObject(PutObjectArgs.builder()
                    .bucket(bucket)
                    .object(key)
                    .stream(source, file.getSize(), -1)
                    .contentType(contentType)
                    .build());
        } catch (Exception ex) {
            log.warn("MinIO 写入失败 bucket={} key={}", bucket, key, ex);
            throw new ServiceUnavailableException("封面存储暂时不可用，请稍后重试");
        }
        return new StoredObject(key, contentType, file.getSize());
    }

    /** 站内背景上传：图片或视频，自动按类型选择前缀与大小上限；返回对象信息由服务落库 */
    public StoredObject uploadWallpaper(MultipartFile file) {
        if (file == null || file.isEmpty()) {
            throw new IllegalArgumentException("请选择要上传的背景文件");
        }
        String contentType = normalizeType(file.getContentType());
        String imageExt = ALLOWED_TYPES.get(contentType);
        String videoExt = VIDEO_TYPES.get(contentType);
        boolean isVideo = videoExt != null;
        String extension = isVideo ? videoExt : imageExt;
        if (extension == null) {
            throw new IllegalArgumentException("背景只支持 JPG、PNG、WebP、GIF 图片或 MP4、WebM、OGV、MOV 视频");
        }
        long limit = isVideo ? videoMaxBytes : maxBytes;
        if (file.getSize() > limit) {
            throw new IllegalArgumentException("文件过大，"
                    + (isVideo ? "视频" : "图片") + "不能超过 " + (limit / 1024 / 1024) + "MB");
        }
        String key = WALLPAPER_KEY_PREFIX + LocalDate.now().format(MONTH) + "/"
                + UUID.randomUUID().toString().replace("-", "") + extension;
        ensureBucket();
        try (InputStream source = file.getInputStream()) {
            client.putObject(PutObjectArgs.builder()
                    .bucket(bucket)
                    .object(key)
                    .stream(source, file.getSize(), -1)
                    .contentType(contentType)
                    .build());
        } catch (Exception ex) {
            log.warn("MinIO 写入失败 bucket={} key={}", bucket, key, ex);
            throw new ServiceUnavailableException("背景存储暂时不可用，请稍后重试");
        }
        return new StoredObject(key, contentType, file.getSize());
    }

    /** 对外可播放地址 */
    public String urlFor(String key) {
        return publicBase + "/blog/v1/media/" + key;
    }

    /**
     * 食记媒体上传：图片或视频，按类型走各自上限，返回可直接引用的地址。
     * 调用方负责校验登录身份。
     */
    public String uploadFoodMedia(MultipartFile file, String ownerKey, String ip) {
        if (file == null || file.isEmpty()) {
            throw new IllegalArgumentException("请选择要上传的图片或视频");
        }
        String contentType = normalizeType(file.getContentType());
        String videoExt = VIDEO_TYPES.get(contentType);
        String imageExt = ALLOWED_TYPES.get(contentType);
        boolean isVideo = videoExt != null;
        String extension = isVideo ? videoExt : imageExt;
        if (extension == null) {
            throw new IllegalArgumentException("只支持 JPG、PNG、WebP、GIF 图片或 MP4、WebM、OGV、MOV 视频");
        }
        long limit = isVideo ? videoMaxBytes : maxBytes;
        if (file.getSize() > limit) {
            throw new IllegalArgumentException((isVideo ? "视频" : "图片") + "过大，不能超过 "
                    + (limit / 1024 / 1024) + "MB");
        }
        String message = "上传太频繁啦，歇一会儿再传";
        if (ownerKey != null && !ownerKey.isBlank()) {
            rateLimiter.check("food-upload", "user", ownerKey, 20, VISITOR_WINDOW, message);
        }
        rateLimiter.check("food-upload", "ip", ip, 40, IP_WINDOW, message);

        String key = FOOD_KEY_PREFIX + LocalDate.now().format(MONTH) + "/"
                + UUID.randomUUID().toString().replace("-", "") + extension;
        ensureBucket();
        try (InputStream source = file.getInputStream()) {
            client.putObject(PutObjectArgs.builder()
                    .bucket(bucket)
                    .object(key)
                    .stream(source, file.getSize(), -1)
                    .contentType(contentType)
                    .build());
        } catch (Exception ex) {
            log.warn("MinIO 写入失败 bucket={} key={}", bucket, key, ex);
            throw new ServiceUnavailableException("媒体存储暂时不可用，请稍后重试");
        }
        return urlFor(key);
    }

    /**
     * 文章配图/配视频上传：图片或视频，按类型走各自上限，返回可直接引用的地址。
     * 调用方负责校验登录身份。
     */
    public String uploadArticleMedia(MultipartFile file, String ownerKey, String ip) {
        if (file == null || file.isEmpty()) {
            throw new IllegalArgumentException("请选择要上传的图片或视频");
        }
        String contentType = normalizeType(file.getContentType());
        String videoExt = VIDEO_TYPES.get(contentType);
        String imageExt = ALLOWED_TYPES.get(contentType);
        boolean isVideo = videoExt != null;
        String extension = isVideo ? videoExt : imageExt;
        if (extension == null) {
            throw new IllegalArgumentException("只支持 JPG、PNG、WebP、GIF 图片或 MP4、WebM、OGV、MOV 视频");
        }
        long limit = isVideo ? videoMaxBytes : maxBytes;
        if (file.getSize() > limit) {
            throw new IllegalArgumentException((isVideo ? "视频" : "图片") + "过大，不能超过 "
                    + (limit / 1024 / 1024) + "MB");
        }
        String message = "上传太频繁啦，歇一会儿再传";
        if (ownerKey != null && !ownerKey.isBlank()) {
            rateLimiter.check("article-upload", "user", ownerKey, 20, VISITOR_WINDOW, message);
        }
        rateLimiter.check("article-upload", "ip", ip, 40, IP_WINDOW, message);

        String key = ARTICLE_KEY_PREFIX + LocalDate.now().format(MONTH) + "/"
                + UUID.randomUUID().toString().replace("-", "") + extension;
        ensureBucket();
        try (InputStream source = file.getInputStream()) {
            client.putObject(PutObjectArgs.builder()
                    .bucket(bucket)
                    .object(key)
                    .stream(source, file.getSize(), -1)
                    .contentType(contentType)
                    .build());
        } catch (Exception ex) {
            log.warn("MinIO 写入失败 bucket={} key={}", bucket, key, ex);
            throw new ServiceUnavailableException("媒体存储暂时不可用，请稍后重试");
        }
        return urlFor(key);
    }

    /** 删除对象；失败只记日志，不影响数据库操作 */
    public void remove(String key) {
        try {
            client.removeObject(RemoveObjectArgs.builder().bucket(bucket).object(key).build());
        } catch (Exception ex) {
            log.warn("MinIO 删除失败 bucket={} key={}", bucket, key, ex);
        }
    }

    /** 上传完成的音频对象 */
    public record StoredObject(String key, String contentType, long sizeBytes) {
    }

    /** 读取媒体流，供媒体代理接口输出 */
    public MediaObject open(String rawKey) {
        String key = normalizeKey(rawKey);
        String fileName = key.substring(key.lastIndexOf('/') + 1);
        String extension = fileName.substring(fileName.lastIndexOf('.') + 1).toLowerCase();
        String contentType = CONTENT_TYPES.getOrDefault("." + extension, "application/octet-stream");
        try {
            StatObjectResponse stat = client.statObject(StatObjectArgs.builder()
                    .bucket(bucket)
                    .object(key)
                    .build());
            InputStream stream = client.getObject(GetObjectArgs.builder()
                    .bucket(bucket)
                    .object(key)
                    .build());
            return new MediaObject(stream, contentType, stat.size());
        } catch (ErrorResponseException ex) {
            String code = ex.errorResponse() == null ? "" : ex.errorResponse().code();
            if ("NoSuchKey".equals(code) || "NoSuchBucket".equals(code)) {
                throw new IllegalArgumentException("媒体不存在");
            }
            log.warn("MinIO 读取失败 bucket={} key={} code={}", bucket, key, code, ex);
            throw new ServiceUnavailableException("媒体读取失败，请稍后重试");
        } catch (Exception ex) {
            log.warn("MinIO 读取失败 bucket={} key={}", bucket, key, ex);
            throw new ServiceUnavailableException("媒体读取失败，请稍后重试");
        }
    }

    /** 按字节区间读取媒体，供视频拖拽/流式播放（HTTP Range）使用 */
    public MediaObject openRange(String rawKey, long offset, long length) {
        String key = normalizeKey(rawKey);
        String fileName = key.substring(key.lastIndexOf('/') + 1);
        String extension = fileName.substring(fileName.lastIndexOf('.') + 1).toLowerCase();
        String contentType = CONTENT_TYPES.getOrDefault("." + extension, "application/octet-stream");
        try {
            StatObjectResponse stat = client.statObject(StatObjectArgs.builder()
                    .bucket(bucket).object(key).build());
            long start = Math.max(0, Math.min(offset, stat.size() - 1));
            long end = Math.min(stat.size() - 1, start + length - 1);
            InputStream stream = client.getObject(GetObjectArgs.builder()
                    .bucket(bucket).object(key)
                    .offset(start).length(end - start + 1)
                    .build());
            return new MediaObject(stream, contentType, end - start + 1);
        } catch (ErrorResponseException ex) {
            String code = ex.errorResponse() == null ? "" : ex.errorResponse().code();
            if ("NoSuchKey".equals(code) || "NoSuchBucket".equals(code)) {
                throw new IllegalArgumentException("媒体不存在");
            }
            log.warn("MinIO 分段读取失败 bucket={} key={} code={}", bucket, key, code, ex);
            throw new ServiceUnavailableException("媒体读取失败，请稍后重试");
        } catch (Exception ex) {
            log.warn("MinIO 分段读取失败 bucket={} key={}", bucket, key, ex);
            throw new ServiceUnavailableException("媒体读取失败，请稍后重试");
        }
    }

    /** 查询媒体总长度，供 Range 响应头使用 */
    public long size(String rawKey) {
        String key = normalizeKey(rawKey);
        try {
            return client.statObject(StatObjectArgs.builder().bucket(bucket).object(key).build()).size();
        } catch (Exception ex) {
            throw new IllegalArgumentException("媒体不存在");
        }
    }

    /** 媒体读取结果，长度未知时由调用方按流式输出 */
    public record MediaObject(InputStream stream, String contentType, long length) {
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
                throw new ServiceUnavailableException("存储暂时不可用，请稍后重试");
            }
        }
    }

    /** 只允许读取本服务写入的动态配图与曲库音频，阻断越权路径 */
    private String normalizeKey(String rawKey) {
        String key = rawKey == null ? "" : rawKey.replace('\\', '/').trim();
        while (key.startsWith("/")) {
            key = key.substring(1);
        }
        if (key.isEmpty() || key.length() > MAX_KEY_LENGTH
                || !(key.startsWith(KEY_PREFIX) || key.startsWith(AUDIO_KEY_PREFIX)
                        || key.startsWith(COVER_KEY_PREFIX) || key.startsWith(WALLPAPER_KEY_PREFIX)
                        || key.startsWith(FOOD_KEY_PREFIX) || key.startsWith(ARTICLE_KEY_PREFIX))
                || key.contains("..")) {
            throw new IllegalArgumentException("媒体地址无效");
        }
        return key;
    }

    private static Map<String, String> mergeTypes() {
        // MIME -> 扩展名的白名单反向成 扩展名 -> MIME，供媒体代理输出
        Map<String, String> map = new HashMap<>();
        ALLOWED_TYPES.forEach((type, extension) -> map.putIfAbsent(extension, type));
        AUDIO_TYPES.forEach((type, extension) -> map.putIfAbsent(extension, type));
        VIDEO_TYPES.forEach((type, extension) -> map.putIfAbsent(extension, type));
        return Map.copyOf(map);
    }

    private String normalizeType(String contentType) {
        if (contentType == null) {
            return "";
        }
        String value = contentType.split(";")[0].trim().toLowerCase();
        return "image/jpg".equals(value) ? "image/jpeg" : value;
    }

    private String requireVisitor(String visitorId) {
        if (visitorId == null || visitorId.isBlank() || visitorId.length() > 64) {
            throw new IllegalArgumentException("缺少有效的访客标识");
        }
        return visitorId;
    }
}
