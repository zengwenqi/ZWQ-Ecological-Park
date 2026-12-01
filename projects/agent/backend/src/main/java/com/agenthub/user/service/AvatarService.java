package com.agenthub.user.service;

import com.agenthub.attachment.storage.FileStorage;
import com.agenthub.common.error.BusinessException;
import com.agenthub.common.error.ErrorCode;
import com.agenthub.common.util.Ulid;
import com.agenthub.user.entity.User;
import com.agenthub.user.mapper.UserMapper;
import com.agenthub.user.vo.UserVO;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.io.InputStream;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * 头像上传与读取。对象存于私有存储桶，对外通过 {@code /api/v1/files/avatars/**} 读取。
 */
@Service
public class AvatarService {

    private static final Logger log = LoggerFactory.getLogger(AvatarService.class);

    private static final long MAX_SIZE = 2L * 1024 * 1024;
    private static final Set<String> ALLOWED_EXTENSIONS = Set.of("jpg", "jpeg", "png", "webp", "gif");
    private static final String AVATAR_DIR = "avatars/";
    /** 本服务托管的头像地址前缀，用于识别可安全删除的旧对象 */
    private static final String PUBLIC_PREFIX = "/api/v1/files/avatars/";
    /** 路径片段仅允许字母数字、下划线与连字符，避免目录穿越 */
    private static final Pattern SAFE_SEGMENT = Pattern.compile("^[A-Za-z0-9_-]+$");
    /** 文件名额外允许扩展名中的点，但不允许以点开头，因此无法构造 ".." */
    private static final Pattern SAFE_FILE = Pattern.compile("^[A-Za-z0-9][A-Za-z0-9._-]*$");

    private final FileStorage fileStorage;
    private final UserMapper userMapper;
    private final UserService userService;

    public AvatarService(FileStorage fileStorage, UserMapper userMapper, UserService userService) {
        this.fileStorage = fileStorage;
        this.userMapper = userMapper;
        this.userService = userService;
    }

    public UserVO uploadAvatar(String userId, MultipartFile file) {
        if (file == null || file.isEmpty()) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "请选择要上传的头像");
        }
        String extension = StringUtils.getFilenameExtension(file.getOriginalFilename());
        String ext = extension == null ? "" : extension.toLowerCase(Locale.ROOT);
        if (!ALLOWED_EXTENSIONS.contains(ext)) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "头像仅支持 JPG、PNG、WEBP、GIF 格式");
        }
        if (file.getSize() > MAX_SIZE) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "头像大小不能超过 2MB");
        }

        User user = userMapper.selectById(userId);
        if (user == null) {
            throw new BusinessException(ErrorCode.UNAUTHORIZED);
        }

        String fileName = Ulid.generate() + "." + ext;
        String relativePath = AVATAR_DIR + userId + "/" + fileName;
        try (InputStream in = file.getInputStream()) {
            fileStorage.store(in, relativePath);
        } catch (IOException ex) {
            throw new BusinessException(ErrorCode.INTERNAL_ERROR, "头像保存失败，请稍后重试");
        }

        removeOldAvatar(user.getAvatarUrl());

        User patch = new User();
        patch.setId(userId);
        patch.setAvatarUrl(PUBLIC_PREFIX + userId + "/" + fileName);
        patch.setUpdatedAt(LocalDateTime.now(ZoneOffset.UTC));
        userMapper.updateById(patch);

        return userService.toVo(userService.findById(userId));
    }

    /**
     * 读取头像流；文件不存在时由 FileStorage 抛出 NOT_FOUND。
     */
    public InputStream open(String userId, String fileName) {
        if (!SAFE_SEGMENT.matcher(userId).matches() || !SAFE_FILE.matcher(fileName).matches()) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "非法的头像地址");
        }
        return fileStorage.open(AVATAR_DIR + userId + "/" + fileName);
    }

    /** 删除旧的托管头像对象，失败只记日志，不影响本次上传 */
    private void removeOldAvatar(String avatarUrl) {
        if (avatarUrl == null || !avatarUrl.startsWith(PUBLIC_PREFIX)) {
            return;
        }
        String tail = avatarUrl.substring(PUBLIC_PREFIX.length());
        int slash = tail.indexOf('/');
        if (slash <= 0 || slash == tail.length() - 1) {
            return;
        }
        String ownerId = tail.substring(0, slash);
        String oldName = tail.substring(slash + 1);
        if (!SAFE_SEGMENT.matcher(ownerId).matches() || !SAFE_FILE.matcher(oldName).matches()) {
            return;
        }
        try {
            fileStorage.delete(AVATAR_DIR + ownerId + "/" + oldName);
        } catch (RuntimeException ex) {
            log.warn("旧头像删除失败 path={}/{}", ownerId, oldName, ex);
        }
    }
}
