package com.agenthub.attachment.storage;

import com.agenthub.common.error.BusinessException;
import com.agenthub.common.error.ErrorCode;
import com.agenthub.config.AppProperties;
import io.minio.BucketExistsArgs;
import io.minio.GetObjectArgs;
import io.minio.MakeBucketArgs;
import io.minio.MinioClient;
import io.minio.PutObjectArgs;
import io.minio.RemoveObjectArgs;
import io.minio.errors.ErrorResponseException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.io.InputStream;

/**
 * MinIO 对象存储，S3 访问地址与凭证由 {@code agenthub.storage.minio.*} 指定；
 * {@code agenthub.storage.type=minio} 时启用。存储桶在首次写入时自动创建。
 */
@Component
@ConditionalOnProperty(prefix = "agenthub.storage", name = "type", havingValue = "minio")
public class MinioFileStorage implements FileStorage {

    private static final Logger log = LoggerFactory.getLogger(MinioFileStorage.class);

    /** MinIO 分片上传的最小分片为 5MiB，未知流长度时必须显式指定 */
    private static final long PART_SIZE = 5L * 1024 * 1024;

    private final MinioClient client;
    private final String bucket;
    private volatile boolean bucketReady;

    @Autowired
    public MinioFileStorage(AppProperties properties) {
        this(build(properties), properties.storage().minio().bucket());
    }

    MinioFileStorage(MinioClient client, String bucket) {
        this.client = client;
        this.bucket = bucket;
    }

    @Override
    public void store(InputStream source, String relativePath) {
        String object = objectKey(relativePath);
        ensureBucket();
        try {
            client.putObject(PutObjectArgs.builder()
                    .bucket(bucket)
                    .object(object)
                    .stream(source, -1, PART_SIZE)
                    .contentType("application/octet-stream")
                    .build());
        } catch (Exception ex) {
            log.warn("MinIO 写入失败 bucket={} object={}", bucket, object, ex);
            throw new BusinessException(ErrorCode.INTERNAL_ERROR, "文件保存失败，请稍后重试");
        }
    }

    @Override
    public InputStream open(String relativePath) {
        String object = objectKey(relativePath);
        try {
            return client.getObject(GetObjectArgs.builder().bucket(bucket).object(object).build());
        } catch (ErrorResponseException ex) {
            String code = ex.errorResponse() == null ? "" : ex.errorResponse().code();
            if ("NoSuchKey".equals(code) || "NoSuchBucket".equals(code)) {
                throw new BusinessException(ErrorCode.NOT_FOUND, "文件不存在");
            }
            log.warn("MinIO 读取失败 bucket={} object={} code={}", bucket, object, code, ex);
            throw new BusinessException(ErrorCode.INTERNAL_ERROR, "文件读取失败，请稍后重试");
        } catch (Exception ex) {
            log.warn("MinIO 读取失败 bucket={} object={}", bucket, object, ex);
            throw new BusinessException(ErrorCode.INTERNAL_ERROR, "文件读取失败，请稍后重试");
        }
    }

    @Override
    public void delete(String relativePath) {
        try {
            client.removeObject(RemoveObjectArgs.builder()
                    .bucket(bucket)
                    .object(objectKey(relativePath))
                    .build());
        } catch (Exception ex) {
            log.warn("MinIO 删除失败 bucket={} path={}", bucket, relativePath, ex);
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
                throw new BusinessException(ErrorCode.INTERNAL_ERROR, "文件存储服务不可用，请稍后重试");
            }
        }
    }

    /** 统一对象键格式，拒绝越级路径 */
    private String objectKey(String relativePath) {
        String key = relativePath == null ? "" : relativePath.replace('\\', '/').trim();
        while (key.startsWith("/")) {
            key = key.substring(1);
        }
        if (key.isEmpty() || key.equals("..") || key.contains("../")) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "非法的存储路径");
        }
        return key;
    }

    private static MinioClient build(AppProperties properties) {
        AppProperties.Storage.Minio minio = properties.storage().minio();
        return MinioClient.builder()
                .endpoint(minio.endpoint())
                .credentials(minio.accessKey(), minio.secretKey())
                .build();
    }
}
