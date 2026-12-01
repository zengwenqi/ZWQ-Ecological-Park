package com.agenthub.blog.controller;

import com.agenthub.blog.common.api.Result;
import com.agenthub.blog.common.web.ClientIp;
import com.agenthub.blog.config.RequireLogin;
import com.agenthub.blog.config.UserContext;
import com.agenthub.blog.dto.UploadView;
import com.agenthub.blog.service.MediaService;
import jakarta.servlet.http.HttpServletRequest;
import java.io.InputStream;
import org.springframework.core.io.InputStreamResource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

/**
 * 图片上传与读取：上传需要访客标识并限流，读取走公开代理便于 &lt;img&gt; 直接引用。
 */
@RestController
@RequestMapping("/blog/v1")
public class MediaController {

    private static final String MEDIA_PATH = "/blog/v1/media/";
    private static final String CACHE_CONTROL = "public, max-age=31536000, immutable";

    private final MediaService mediaService;

    public MediaController(MediaService mediaService) {
        this.mediaService = mediaService;
    }

    @PostMapping(value = "/uploads", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public Result<UploadView> upload(@RequestParam(value = "file", required = false) MultipartFile file,
                                     @RequestHeader(value = "X-Visitor-Id", required = false) String visitorId,
                                     HttpServletRequest servletRequest) {
        String url = mediaService.upload(file, visitorId, ClientIp.of(servletRequest));
        return Result.ok(new UploadView(url));
    }

    /** 文章配图/配视频：登录后上传，图片与视频都支持（视频用于截首帧封面与正文内嵌） */
    @PostMapping(value = "/me/article-media", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @RequireLogin
    public Result<UploadView> uploadArticleMedia(
            @RequestParam(value = "file", required = false) MultipartFile file,
            @RequestAttribute(UserContext.ATTRIBUTE) UserContext context,
            HttpServletRequest servletRequest) {
        String url = mediaService.uploadArticleMedia(file, "u" + context.userId(), ClientIp.of(servletRequest));
        return Result.ok(new UploadView(url));
    }

    @GetMapping("/media/**")
    public ResponseEntity<InputStreamResource> media(
            HttpServletRequest servletRequest,
            @RequestHeader(value = HttpHeaders.RANGE, required = false) String range) {
        String uri = servletRequest.getRequestURI();
        int index = uri.indexOf(MEDIA_PATH);
        String key = index < 0 ? "" : uri.substring(index + MEDIA_PATH.length());

        // 视频背景需要 Range 才能流式播放/拖动；解析 bytes=start-end（也兼容 bytes=start-）
        if (range != null && range.startsWith("bytes=")) {
            try {
                String spec = range.substring(6).trim();
                int dash = spec.indexOf('-');
                if (dash > 0) {
                    long start = Long.parseLong(spec.substring(0, dash));
                    long total = mediaService.size(key);
                    if (start >= total) {
                        return ResponseEntity.status(416)
                                .header(HttpHeaders.CONTENT_RANGE, "bytes */" + total).build();
                    }
                    long end = dash + 1 < spec.length()
                            ? Math.min(Long.parseLong(spec.substring(dash + 1)), total - 1)
                            : total - 1;
                    MediaService.MediaObject part = mediaService.openRange(key, start, end - start + 1);
                    return ResponseEntity.status(206)
                            .contentType(MediaType.parseMediaType(part.contentType()))
                            .contentLength(part.length())
                            .header(HttpHeaders.CONTENT_RANGE, "bytes " + start + "-" + end + "/" + total)
                            .header(HttpHeaders.ACCEPT_RANGES, "bytes")
                            .header(HttpHeaders.CACHE_CONTROL, CACHE_CONTROL)
                            .header("X-Content-Type-Options", "nosniff")
                            .body(new InputStreamResource(part.stream()));
                }
            } catch (NumberFormatException ignored) {
                // 非法 Range 头回退为完整响应
            }
        }

        MediaService.MediaObject object = mediaService.open(key);
        InputStream stream = object.stream();
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType(object.contentType()))
                .contentLength(object.length())
                .header(HttpHeaders.ACCEPT_RANGES, "bytes")
                // 公开媒体允许跨域读取：前端编辑器需要 crossOrigin 截取视频首帧做封面
                .header(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN, "*")
                .header(HttpHeaders.CACHE_CONTROL, CACHE_CONTROL)
                .header("X-Content-Type-Options", "nosniff")
                .body(new InputStreamResource(stream));
    }
}
