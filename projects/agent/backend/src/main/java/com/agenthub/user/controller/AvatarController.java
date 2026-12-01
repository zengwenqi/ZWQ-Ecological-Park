package com.agenthub.user.controller;

import com.agenthub.auth.security.AuthPrincipal;
import com.agenthub.common.api.Result;
import com.agenthub.user.service.AvatarService;
import com.agenthub.user.vo.UserVO;
import org.springframework.core.io.InputStreamResource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.util.Locale;

/**
 * 头像上传与公开读取。读取接口无需登录，见 {@code SecurityConfig} 白名单。
 */
@RestController
public class AvatarController {

    private static final long CACHE_SECONDS = 365L * 24 * 60 * 60;

    private final AvatarService avatarService;

    public AvatarController(AvatarService avatarService) {
        this.avatarService = avatarService;
    }

    /** 头像统一由身份中心（SSO）维护，控制面禁止本地上传；读取接口保持开放。 */
    @PostMapping(value = "/users/me/avatar", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public Result<UserVO> upload(@AuthenticationPrincipal AuthPrincipal principal,
                                 @RequestPart("file") MultipartFile file) {
        throw new com.agenthub.common.error.BusinessException(
                com.agenthub.common.error.ErrorCode.BAD_REQUEST,
                "头像请在身份中心修改，控制面已禁止本地上传");
    }

    @GetMapping("/files/avatars/{userId}/{fileName}")
    public ResponseEntity<InputStreamResource> read(@PathVariable("userId") String userId,
                                                    @PathVariable("fileName") String fileName) {
        MediaType mediaType = mediaTypeOf(fileName);
        // 文件名含 ULID，内容不会被覆盖，可长期缓存
        return ResponseEntity.ok()
                .header(HttpHeaders.CACHE_CONTROL, "public, max-age=" + CACHE_SECONDS + ", immutable")
                .contentType(mediaType)
                .body(new InputStreamResource(avatarService.open(userId, fileName)));
    }

    private MediaType mediaTypeOf(String fileName) {
        int dot = fileName.lastIndexOf('.');
        String ext = dot < 0 ? "" : fileName.substring(dot + 1).toLowerCase(Locale.ROOT);
        return switch (ext) {
            case "jpg", "jpeg" -> MediaType.IMAGE_JPEG;
            case "png" -> MediaType.IMAGE_PNG;
            case "webp" -> MediaType.parseMediaType("image/webp");
            case "gif" -> MediaType.IMAGE_GIF;
            default -> MediaType.APPLICATION_OCTET_STREAM;
        };
    }
}
