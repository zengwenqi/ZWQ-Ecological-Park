package com.agenthub.user.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.agenthub.user.entity.User;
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
 * 订阅身份中心的资料变更广播，刷新本地用户镜像（昵称/头像）。
 *
 * <p>头像上传走同一个频道，因此账号中心改昵称或换头像都会实时同步到这里；
 * 不再需要用户退出重新登录。消息为即发即弃，偶发丢失由下次登录 syncSso 兜底。</p>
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

    /** 不做非空判断：null / 空串即表示清空，与 SSO 的语义保持一致 */
    private record Event(String type, String sub, String nickname, String avatarUrl, long updatedAt) {
    }
}
