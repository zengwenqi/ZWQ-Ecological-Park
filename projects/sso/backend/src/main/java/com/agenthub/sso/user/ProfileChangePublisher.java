package com.agenthub.sso.user;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.charset.StandardCharsets;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

/**
 * 账号资料变更广播：昵称/头像更新后通知已接入的业务系统（agent/blog/portal）刷新本地镜像。
 *
 * <p>发送失败只告警，不阻断用户在账号中心的资料保存——SSO 仍是唯一事实来源，
 * 业务系统下次登录会重新拉取。消息为即发即弃，接收端按 sub 覆盖本地镜像。</p>
 */
@Component
public class ProfileChangePublisher {

    /** 资料变更频道；各业务系统订阅同一频道 */
    public static final String CHANNEL = "agenthub:sso:profile:changed";

    private static final Logger log = LoggerFactory.getLogger(ProfileChangePublisher.class);

    private final StringRedisTemplate redis;
    private final ObjectMapper mapper;

    public ProfileChangePublisher(StringRedisTemplate redis, ObjectMapper mapper) {
        this.redis = redis;
        this.mapper = mapper;
    }

    /**
     * @param sub       身份中心用户 ID（业务系统以此为主键定位本地镜像）
     * @param nickname  最新昵称，可为 null（表示清空）
     * @param avatarUrl 最新头像，可为 null（表示清空）
     */
    public void publish(String sub, String nickname, String avatarUrl) {
        if (sub == null || sub.isBlank()) {
            return;
        }
        try {
            Event event = new Event("PROFILE_CHANGED", sub, nickname, avatarUrl, System.currentTimeMillis());
            redis.convertAndSend(CHANNEL, mapper.writeValueAsString(event));
        } catch (JsonProcessingException ex) {
            log.warn("账号资料变更消息序列化失败 sub={}", sub, ex);
        } catch (Exception ex) {
            log.warn("账号资料变更广播失败 sub={}（不影响本次资料保存）", sub, ex);
        }
    }

    /** 与各业务系统共享的消息结构：字段名保持一致，null 表示清空 */
    public record Event(String type, String sub, String nickname, String avatarUrl, long updatedAt) {
    }
}
