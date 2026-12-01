package com.agenthub.chat.stream;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.listener.ChannelTopic;
import org.springframework.data.redis.listener.RedisMessageListenerContainer;

import java.nio.charset.StandardCharsets;

/**
 * 跨节点取消广播订阅（docs/04 §3.11）。
 *
 * <p>每个实例订阅 {@link StreamRegistry#CANCEL_CHANNEL}，收到消息后只取消本进程持有的任务，
 * 保证 SSE 连接与取消句柄留在同一节点。</p>
 */
@Configuration
public class StreamCancelConfig {

    @Bean
    public RedisMessageListenerContainer streamCancelListenerContainer(RedisConnectionFactory connectionFactory,
                                                                       StreamRegistry streamRegistry) {
        RedisMessageListenerContainer container = new RedisMessageListenerContainer();
        container.setConnectionFactory(connectionFactory);
        container.addMessageListener(
                (message, pattern) -> streamRegistry.onCancelEvent(
                        new String(message.getBody(), StandardCharsets.UTF_8)),
                new ChannelTopic(StreamRegistry.CANCEL_CHANNEL));
        return container;
    }
}
