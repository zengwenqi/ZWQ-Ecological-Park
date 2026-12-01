package com.agenthub.portal.web;

import com.agenthub.portal.common.api.Result;
import com.agenthub.portal.feed.FeedService;
import com.agenthub.portal.project.ManifestService;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.connection.RedisConnection;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 健康与自检：清单告警、文章缓存状态、Redis 连通性。
 */
@RestController
@RequestMapping("/portal/v1")
public class HealthController {

    private final ManifestService manifestService;
    private final FeedService feedService;
    private final StringRedisTemplate redisTemplate;
    private final boolean authEnabled;

    public HealthController(ManifestService manifestService,
                            FeedService feedService,
                            StringRedisTemplate redisTemplate,
                            @Value("${portal.oidc.enabled:false}") boolean authEnabled) {
        this.manifestService = manifestService;
        this.feedService = feedService;
        this.redisTemplate = redisTemplate;
        this.authEnabled = authEnabled;
    }

    @GetMapping("/health")
    public Result<Map<String, Object>> health() {
        List<String> warnings = manifestService.warnings();
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("status", warnings.isEmpty() && !feedService.degraded() ? "UP" : "DEGRADED");

        Map<String, Object> manifests = new LinkedHashMap<>();
        manifests.put("count", manifestService.projects().size());
        manifests.put("warnings", warnings);
        data.put("manifests", manifests);

        data.put("feed", feedService.health());

        Map<String, Object> auth = new LinkedHashMap<>();
        auth.put("enabled", authEnabled);
        auth.put("redis", redisStatus());
        data.put("auth", auth);
        return Result.ok(data);
    }

    private String redisStatus() {
        RedisConnection connection = null;
        try {
            if (redisTemplate.getConnectionFactory() == null) {
                return "DOWN";
            }
            connection = redisTemplate.getConnectionFactory().getConnection();
            return "PONG".equalsIgnoreCase(connection.ping()) ? "UP" : "DOWN";
        } catch (Exception ex) {
            return "DOWN";
        } finally {
            if (connection != null) {
                connection.close();
            }
        }
    }
}
