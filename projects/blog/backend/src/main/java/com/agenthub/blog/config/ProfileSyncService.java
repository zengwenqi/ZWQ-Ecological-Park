package com.agenthub.blog.config;

import com.agenthub.blog.entity.BlogUser;
import com.agenthub.blog.service.UserService;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.charset.StandardCharsets;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.listener.ChannelTopic;
import org.springframework.data.redis.listener.RedisMessageListenerContainer;

/**
 * 订阅身份中心的资料变更广播，刷新博客本地用户镜像（昵称/头像）。
 *
 * <p>账号中心改昵称或上传头像都会触发；消息偶发丢失由下次 OIDC 登录 syncSso 兜底。</p>
 */
@Configuration
public class ProfileSyncService {

    private static final String CHANNEL = "agenthub:sso:profile:changed";
    private static final Logger log = LoggerFactory.getLogger(ProfileSyncService.class);

    private final StringRedisTemplate redis;
    private final UserService userService;
    private final ObjectMapper mapper;

    public ProfileSyncService(StringRedisTemplate redis, UserService userService, ObjectMapper mapper) {
        this.redis = redis;
        this.userService = userService;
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
                int updated = userService.applySsoProfile(event.sub(), event.nickname(), event.avatarUrl());
                if (updated > 0) {
                    log.info("已同步统一身份资料 sub={} nickname={}", event.sub(), event.nickname());
                }
            } catch (Exception ex) {
                log.warn("处理统一身份资料变更消息失败", ex);
            }
        }, new ChannelTopic(CHANNEL));
        return container;
    }

    private record Event(String type, String sub, String nickname, String avatarUrl, long updatedAt) {
    }
}
