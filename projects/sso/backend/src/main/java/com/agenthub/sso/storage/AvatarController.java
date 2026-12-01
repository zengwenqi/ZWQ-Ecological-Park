package com.agenthub.sso.storage;

import com.agenthub.sso.auth.UserView;
import com.agenthub.sso.oidc.SsoSessionService;
import com.agenthub.sso.user.SsoUser;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.core.io.InputStreamResource;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.time.Duration;
import java.util.Map;

/**
 * 头像接口：上传需要登录，读取公开（三方站点要能直接展示 picture 声明）。
 */
@RestController
public class AvatarController {

    private final AvatarService avatars;
    private final SsoSessionService sessions;

    public AvatarController(AvatarService avatars, SsoSessionService sessions) {
        this.avatars = avatars;
        this.sessions = sessions;
    }

    @PostMapping("/api/account/avatar")
    public Map<String, Object> upload(@RequestParam("file") MultipartFile file, HttpServletRequest request) {
        SsoUser user = sessions.requireUser(request);
        SsoUser updated = avatars.upload(user, file);
        return Map.of("user", UserView.of(updated));
    }

    @GetMapping("/files/avatars/{userId}/{fileName}")
    public ResponseEntity<InputStreamResource> read(@PathVariable String userId, @PathVariable String fileName) {
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType(avatars.contentTypeOf(fileName)))
                .cacheControl(CacheControl.maxAge(Duration.ofDays(7)).cachePublic())
                .body(new InputStreamResource(avatars.open(userId, fileName)));
    }
}
