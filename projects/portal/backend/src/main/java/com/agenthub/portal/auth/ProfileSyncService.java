package com.agenthub.portal.auth;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.core.Cursor;
import org.springframework.data.redis.core.ScanOptions;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.listener.ChannelTopic;
import org.springframework.data.redis.listener.RedisMessageListenerContainer;

/**
 * 订阅身份中心的资料变更广播，刷新门户会话快照里的昵称/头像。
 *
 * <p>门户没有本地用户表，身份资料存在 Redis 的 {@code portal:sid:*} 会话里，
 * 因此收到消息后扫描会话、按 sub 匹配重写对应字段（保留原 TTL）。
 * 消息偶发丢失时，门户会在用户下次登录时重新从 id_token 取最新资料。</p>
 */
@Configuration
public class ProfileSyncService {

    private static final String CHANNEL = "agenthub:sso:profile:changed";
    private static final String KEY_PREFIX = "portal:sid:";
    private static final Logger log = LoggerFactory.getLogger(ProfileSyncService.class);

    private final StringRedisTemplate redis;
    private final ObjectMapper mapper;

    public ProfileSyncService(StringRedisTemplate redis, ObjectMapper mapper) {
        this.redis = redis;
        this.mapper = mapper;
    }

    @Bean
    public RedisMessageListenerContainer profileSyncListenerContainer(RedisConnectionFactory connectionFactory) {
        RedisMessageListenerContainer container = new RedisMessageListenerContainer();
        container.setConnectionFactory(connectionFactory);
        container.addMessageListener((message, pattern) -> {
            try {
                Event event = mapper.readValue(new String(message.getBody(), StandardCharsets.UTF_8), Event.class);
                if (!"PROFILE_CHANGED".equals(event.type())) {
                    return;
                }
                int updated = refreshSessions(event.sub(), event.nickname(), event.avatarUrl());
                if (updated > 0) {
                    log.info("已同步统一身份资料到门户会话 sub={} sessions={}", event.sub(), updated);
                }
            } catch (Exception ex) {
                log.warn("处理统一身份资料变更消息失败", ex);
            }
        }, new ChannelTopic(CHANNEL));
        return container;
    }

    /** 扫描会话 key，按 sub 匹配并重写昵称/头像；空值表示清空 */
    private int refreshSessions(String sub, String nickname, String avatarUrl) {
        int updated = 0;
        ScanOptions options = ScanOptions.scanOptions().match(KEY_PREFIX + "*").count(100).build();
        try (Cursor<byte[]> cursor = redis.getConnectionFactory().getConnection().keyCommands().scan(options)) {
            while (cursor.hasNext()) {
                String key = new String(cursor.next(), StandardCharsets.UTF_8);
                String json = redis.opsForValue().get(key);
                if (json == null) {
                    continue;
                }
                PortalSessionService.Session session;
                try {
                    session = mapper.readValue(json, PortalSessionService.Session.class);
                } catch (Exception ex) {
                    continue;
                }
                if (session == null || !sub.equals(session.sub())) {
                    continue;
                }
                PortalSessionService.Session refreshed = new PortalSessionService.Session(
                        session.sub(), session.username(),
                        nickname == null || nickname.isBlank() ? null : nickname.trim(),
                        avatarUrl == null || avatarUrl.isBlank() ? null : avatarUrl.trim(),
                        session.role(), session.createdAt(), session.lastSeenAt());
                Long ttl = redis.getExpire(key);
                Duration ttlDuration = (ttl == null || ttl <= 0) ? Duration.ofDays(7) : Duration.ofSeconds(ttl);
                redis.opsForValue().set(key, mapper.writeValueAsString(refreshed), ttlDuration);
                updated++;
            }
        } catch (Exception ex) {
            log.warn("扫描门户会话失败 sub={}", sub, ex);
        }
        return updated;
    }

    private record Event(String type, String sub, String nickname, String avatarUrl, long updatedAt) {
    }
}
