package com.agenthub.sso.storage;

import com.agenthub.sso.common.ApiException;
import com.agenthub.sso.oidc.OidcProperties;
import com.agenthub.sso.user.SsoUser;
import com.agenthub.sso.user.SsoUserService;
import io.minio.BucketExistsArgs;
import io.minio.GetObjectArgs;
import io.minio.MakeBucketArgs;
import io.minio.MinioClient;
import io.minio.PutObjectArgs;
import io.minio.RemoveObjectArgs;
import io.minio.errors.ErrorResponseException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import org.springframework.web.multipart.MultipartFile;

import java.io.InputStream;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * 头像存储：写 MinIO 私有桶，对外经 {@code /files/avatars/**} 读取。
 *
 * <p>入库的是绝对地址，因为 OIDC 的 {@code picture} 声明会被三方站点直接渲染，
 * 相对地址在别的域名下会失效。</p>
 */
@Service
public class AvatarService {

    private static final Logger log = LoggerFactory.getLogger(AvatarService.class);

    private static final String AVATAR_DIR = "avatars/";
    private static final String PUBLIC_PATH = "/files/avatars/";
    private static final Map<String, String> ALLOWED = Map.of(
            "image/jpeg", ".jpg",
            "image/png", ".png",
            "image/webp", ".webp",
            "image/gif", ".gif");
    private static final Map<String, String> CONTENT_TYPES = Map.of(
            "jpg", "image/jpeg",
            "jpeg", "image/jpeg",
            "png", "image/png",
            "webp", "image/webp",
            "gif", "image/gif");
    private static final Pattern SAFE_SEGMENT = Pattern.compile("^[A-Za-z0-9_-]+$");
    private static final Pattern SAFE_FILE = Pattern.compile("^[A-Za-z0-9][A-Za-z0-9._-]*$");

    private final MinioClient client;
    private final String bucket;
    private final String publicBase;
    private final long maxBytes;
    private final SsoUserService users;
    private volatile boolean bucketReady;

    public AvatarService(SsoStorageProperties properties, OidcProperties oidc, SsoUserService users) {
        this.client = MinioClient.builder()
                .endpoint(properties.endpoint())
                .credentials(properties.accessKey(), properties.secretKey())
                .build();
        this.bucket = properties.bucket();
        this.publicBase = StringUtils.hasText(properties.publicBase())
                ? properties.publicBase()
                : oidc.issuer().replaceAll("/+$", "");
        this.maxBytes = properties.maxBytes();
        this.users = users;
    }

    /** 上传头像并回写账号资料，返回最新用户 */
    public SsoUser upload(SsoUser user, MultipartFile file) {
        if (file == null || file.isEmpty()) {
            throw ApiException.badRequest("请选择要上传的图片");
        }
        if (file.getSize() > maxBytes) {
            throw ApiException.badRequest("头像不能超过 " + (maxBytes / 1024 / 1024) + "MB");
        }
        String contentType = file.getContentType() == null ? "" : file.getContentType().toLowerCase(Locale.ROOT);
        String extension = ALLOWED.get(contentType);
        if (extension == null) {
            throw ApiException.badRequest("头像仅支持 JPG、PNG、WEBP、GIF");
        }

        String fileName = UUID.randomUUID().toString().replace("-", "") + extension;
        String key = AVATAR_DIR + user.getId() + "/" + fileName;
        ensureBucket();
        try (InputStream source = file.getInputStream()) {
            client.putObject(PutObjectArgs.builder()
                    .bucket(bucket)
                    .object(key)
                    .stream(source, file.getSize(), -1)
                    .contentType(contentType)
                    .build());
        } catch (Exception ex) {
            log.warn("头像写入失败 bucket={} key={}", bucket, key, ex);
            throw ApiException.badRequest("头像保存失败，请稍后重试");
        }

        removeOld(user.getAvatarUrl());
        return users.updateProfile(user.getId(), null, publicBase + PUBLIC_PATH + user.getId() + "/" + fileName);
    }

    /** 读取头像流；路径片段严格校验，杜绝目录穿越 */
    public InputStream open(String userId, String fileName) {
        if (!SAFE_SEGMENT.matcher(userId).matches() || !SAFE_FILE.matcher(fileName).matches()) {
            throw ApiException.badRequest("非法的头像地址");
        }
        try {
            return client.getObject(GetObjectArgs.builder()
                    .bucket(bucket)
                    .object(AVATAR_DIR + userId + "/" + fileName)
                    .build());
        } catch (ErrorResponseException ex) {
            String code = ex.errorResponse() == null ? "" : ex.errorResponse().code();
            if ("NoSuchKey".equals(code) || "NoSuchBucket".equals(code)) {
                throw ApiException.notFound("头像不存在");
            }
            throw ApiException.notFound("头像读取失败");
        } catch (Exception ex) {
            log.warn("头像读取失败 key={}/{}", userId, fileName, ex);
            throw ApiException.notFound("头像读取失败");
        }
    }

    public String contentTypeOf(String fileName) {
        int dot = fileName == null ? -1 : fileName.lastIndexOf('.');
        String ext = dot < 0 ? "" : fileName.substring(dot + 1).toLowerCase(Locale.ROOT);
        return CONTENT_TYPES.getOrDefault(ext, "application/octet-stream");
    }

    /** 换头像时删掉旧对象，失败只记日志 */
    private void removeOld(String avatarUrl) {
        String prefix = publicBase + PUBLIC_PATH;
        if (avatarUrl == null || !avatarUrl.startsWith(prefix)) {
            return;
        }
        String tail = avatarUrl.substring(prefix.length());
        int slash = tail.indexOf('/');
        if (slash <= 0 || slash >= tail.length() - 1) {
            return;
        }
        String owner = tail.substring(0, slash);
        String name = tail.substring(slash + 1);
        if (!SAFE_SEGMENT.matcher(owner).matches() || !SAFE_FILE.matcher(name).matches()) {
            return;
        }
        try {
            client.removeObject(RemoveObjectArgs.builder()
                    .bucket(bucket)
                    .object(AVATAR_DIR + owner + "/" + name)
                    .build());
        } catch (Exception ex) {
            log.warn("旧头像删除失败 key={}/{}", owner, name, ex);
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
                    log.info("头像桶已创建 bucket={}", bucket);
                }
                bucketReady = true;
            } catch (Exception ex) {
                log.warn("头像桶初始化失败 bucket={}", bucket, ex);
                throw ApiException.badRequest("头像存储暂时不可用，请稍后重试");
            }
        }
    }
}
