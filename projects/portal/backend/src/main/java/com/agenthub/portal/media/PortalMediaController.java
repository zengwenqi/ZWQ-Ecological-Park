package com.agenthub.portal.media;

import jakarta.servlet.http.HttpServletRequest;
import java.io.InputStream;
import org.springframework.core.io.InputStreamResource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 公开媒体代理：{@code <img>} / {@code <video>} 直接引用，支持 Range 拖动播放。
 */
@RestController
@RequestMapping("/portal/v1")
public class PortalMediaController {

    private static final String MEDIA_PATH = "/portal/v1/media/";
    private static final String CACHE_CONTROL = "public, max-age=31536000, immutable";

    private final PortalMediaService mediaService;

    public PortalMediaController(PortalMediaService mediaService) {
        this.mediaService = mediaService;
    }

    @GetMapping("/media/**")
    public ResponseEntity<InputStreamResource> media(
            HttpServletRequest servletRequest,
            @RequestHeader(value = HttpHeaders.RANGE, required = false) String range) {
        String uri = servletRequest.getRequestURI();
        int index = uri.indexOf(MEDIA_PATH);
        String key = index < 0 ? "" : uri.substring(index + MEDIA_PATH.length());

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
                    PortalMediaService.MediaObject part = mediaService.openRange(key, start, end - start + 1);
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

        PortalMediaService.MediaObject object = mediaService.open(key);
        InputStream stream = object.stream();
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType(object.contentType()))
                .contentLength(object.length())
                .header(HttpHeaders.ACCEPT_RANGES, "bytes")
                .header(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN, "*")
                .header(HttpHeaders.CACHE_CONTROL, CACHE_CONTROL)
                .header("X-Content-Type-Options", "nosniff")
                .body(new InputStreamResource(stream));
    }
}
