package com.agenthub.chat.stream;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 运行中的生成任务登记表，支撑 {@code POST /messages/{id}/stop}。
 *
 * <p>取消句柄只存在于持有 SSE 连接的进程内；同时在 Redis 登记
 * {@code agenthub:stream:running:{messageId}} 归属用户，其他节点收到停止请求时
 * 校验归属后通过 {@link #CANCEL_CHANNEL} 广播，由持有连接的节点执行取消（docs/04 §3.11）。
 * Redis 不可用时只保留本节点取消能力，不影响生成链路。</p>
 */
@Component
public class StreamRegistry {

    private static final Logger log = LoggerFactory.getLogger(StreamRegistry.class);

    /** 跨节点取消广播频道 */
    public static final String CANCEL_CHANNEL = "agenthub:stream:cancel";
    private static final String KEY_PREFIX = "agenthub:stream:running:";
    /** 登记有效期，覆盖单轮生成的最长耗时 */
    private static final Duration TTL = Duration.ofMinutes(10);

    private final Map<String, Entry> running = new ConcurrentHashMap<>();
    private final StringRedisTemplate redisTemplate;

    public StreamRegistry(StringRedisTemplate redisTemplate) {
        this.redisTemplate = redisTemplate;
    }

    private record Entry(String userId, Runnable cancel) {
    }

    public void register(String messageId, String userId, Runnable cancel) {
        running.put(messageId, new Entry(userId, cancel));
        try {
            redisTemplate.opsForValue().set(KEY_PREFIX + messageId, userId, TTL);
        } catch (RuntimeException ex) {
            log.warn("流任务登记写入 Redis 失败，跨节点停止不可用 messageId={} error={}",
                    messageId, ex.getMessage());
        }
    }

    public void unregister(String messageId) {
        running.remove(messageId);
        try {
            redisTemplate.delete(KEY_PREFIX + messageId);
        } catch (RuntimeException ex) {
            log.warn("流任务登记清理失败 messageId={} error={}", messageId, ex.getMessage());
        }
    }

    /**
     * 取消指定用户的消息生成；消息不在生成中或不属于该用户时返回 false。
     *
     * <p>本节点持有连接时直接取消；否则按 Redis 登记校验归属后广播到其他节点。</p>
     */
    public boolean cancel(String messageId, String userId) {
        Entry entry = running.get(messageId);
        if (entry != null) {
            if (!entry.userId().equals(userId)) {
                return false;
            }
            entry.cancel().run();
            return true;
        }
        try {
            String owner = redisTemplate.opsForValue().get(KEY_PREFIX + messageId);
            if (owner == null || !owner.equals(userId)) {
                return false;
            }
            redisTemplate.convertAndSend(CANCEL_CHANNEL, messageId);
            return true;
        } catch (RuntimeException ex) {
            log.warn("跨节点取消广播失败 messageId={} error={}", messageId, ex.getMessage());
            return false;
        }
    }

    /**
     * 收到其他节点的取消广播：仅持有该任务的节点执行取消，其余节点忽略。
     */
    public void onCancelEvent(String messageId) {
        Entry entry = running.get(messageId);
        if (entry == null) {
            return;
        }
        log.info("收到跨节点取消广播 messageId={} userId={}", messageId, entry.userId());
        entry.cancel().run();
    }
}
