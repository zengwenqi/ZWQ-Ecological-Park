package com.agenthub.portal.storage;

import com.agenthub.portal.common.error.ApiException;
import com.agenthub.portal.config.PortalProperties;
import io.minio.BucketExistsArgs;
import io.minio.GetObjectArgs;
import io.minio.ListObjectsArgs;
import io.minio.MakeBucketArgs;
import io.minio.MinioClient;
import io.minio.PutObjectArgs;
import io.minio.RemoveObjectArgs;
import io.minio.StatObjectArgs;
import io.minio.errors.ErrorResponseException;
import io.minio.messages.Item;
import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * 内容对象存储：站点 YAML 与项目 JSON 都写 MinIO，媒体之外再提供一个文本读写通道。
 *
 * <p>键空间与媒体分开：媒体在 {@code portal/}，内容在 {@code meta/}，互不干扰。</p>
 */
@Component
public class MinioContentStore {

    private static final Logger log = LoggerFactory.getLogger(MinioContentStore.class);

    private final MinioClient client;
    private final String bucket;
    private volatile boolean bucketReady;

    public MinioContentStore(PortalProperties properties) {
        PortalProperties.Media config = properties.media();
        this.client = MinioClient.builder()
                .endpoint(config.endpoint())
                .credentials(config.accessKey(), config.secretKey())
                .build();
        this.bucket = config.bucket();
    }

    public record StoredObject(String key, long size, Instant lastModified) {
    }

    public String storageLocation() {
        return "minio://" + bucket;
    }

    public String location(String key) {
        return storageLocation() + "/" + key;
    }

    /** 读取 UTF-8 文本；对象不存在时返回空，而不是抛 404 */
    public Optional<String> readText(String key) {
        ensureBucket();
        try (InputStream in = client.getObject(GetObjectArgs.builder()
                .bucket(bucket)
                .object(key)
                .build())) {
            return Optional.of(new String(in.readAllBytes(), StandardCharsets.UTF_8));
        } catch (ErrorResponseException ex) {
            if (missing(ex)) {
                return Optional.empty();
            }
            log.warn("MinIO 内容读取失败 bucket={} key={}", bucket, key, ex);
            throw storageUnavailable();
        } catch (Exception ex) {
            log.warn("MinIO 内容读取失败 bucket={} key={}", bucket, key, ex);
            throw storageUnavailable();
        }
    }

    public void writeText(String key, String text, String contentType) {
        ensureBucket();
        byte[] bytes = text.getBytes(StandardCharsets.UTF_8);
        try (InputStream in = new ByteArrayInputStream(bytes)) {
            client.putObject(PutObjectArgs.builder()
                    .bucket(bucket)
                    .object(key)
                    .stream(in, bytes.length, -1)
                    .contentType(contentType)
                    .build());
        } catch (Exception ex) {
            log.warn("MinIO 内容写入失败 bucket={} key={}", bucket, key, ex);
            throw storageUnavailable();
        }
    }

    public List<StoredObject> list(String prefix) {
        ensureBucket();
        List<StoredObject> objects = new ArrayList<>();
        try {
            for (io.minio.Result<Item> result : client.listObjects(ListObjectsArgs.builder()
                    .bucket(bucket)
                    .prefix(prefix)
                    .recursive(true)
                    .build())) {
                Item item = result.get();
                String key = item.objectName();
                if (key == null || key.endsWith("/")) {
                    continue;
                }
                objects.add(new StoredObject(key, item.size(),
                        item.lastModified() == null ? Instant.EPOCH : item.lastModified().toInstant()));
            }
        } catch (Exception ex) {
            log.warn("MinIO 内容列表失败 bucket={} prefix={}", bucket, prefix, ex);
            throw storageUnavailable();
        }
        return objects;
    }

    /** 删除对象；返回 false 表示对象本来就不存在 */
    public boolean delete(String key) {
        ensureBucket();
        try {
            client.statObject(StatObjectArgs.builder().bucket(bucket).object(key).build());
            client.removeObject(RemoveObjectArgs.builder().bucket(bucket).object(key).build());
            return true;
        } catch (ErrorResponseException ex) {
            if (missing(ex)) {
                return false;
            }
            log.warn("MinIO 内容删除失败 bucket={} key={}", bucket, key, ex);
            throw storageUnavailable();
        } catch (Exception ex) {
            log.warn("MinIO 内容删除失败 bucket={} key={}", bucket, key, ex);
            throw storageUnavailable();
        }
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

    private boolean missing(ErrorResponseException ex) {
        String code = ex.errorResponse() == null ? "" : ex.errorResponse().code();
        return "NoSuchKey".equals(code) || "NoSuchBucket".equals(code);
    }

    private ApiException storageUnavailable() {
        return ApiException.serviceUnavailable(50312,
                "内容存储暂时不可用，请确认 MinIO 已启动后重试");
    }
}
