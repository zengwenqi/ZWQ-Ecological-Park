package com.agenthub.common.idempotency;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;

/**
 * 幂等记录存储，契约见 05 §10.4、§7.4。
 *
 * <p>键为 {@code userId + requestId}，窗口 24 小时。首次请求写入 {@code processing}，
 * 完成后覆盖为首次响应（JSON 响应体或 SSE 帧序列）；重复请求按状态返回
 * 首次结果、{@code 10009} 或 {@code 10010}。Redis 不可用时放行，避免缓存故障阻断写入。</p>
 */
@Service
public class IdempotencyService {

    private static final Logger log = LoggerFactory.getLogger(IdempotencyService.class);

    private static final Duration WINDOW = Duration.ofHours(24);
    private static final String KEY_PREFIX = "agenthub:idem:";
    private static final String STATE_PROCESSING = "processing";
    private static final String STATE_DONE = "done";
    private static final String KIND_JSON = "json";
    private static final String KIND_SSE = "sse";
    /** SSE 帧缓存上限，超过后只保留状态不再重放，避免大回答挤占 Redis */
    private static final int MAX_FRAME_CHARS = 512 * 1024;

    private final StringRedisTemplate redisTemplate;
    private final ObjectMapper objectMapper;

    public IdempotencyService(StringRedisTemplate redisTemplate, ObjectMapper objectMapper) {
        this.redisTemplate = redisTemplate;
        this.objectMapper = objectMapper;
    }

    public Begin begin(String userId, String requestId, String hash) {
        String key = key(userId, requestId);
        State initial = new State(hash, STATE_PROCESSING, null, null, null, null, null);
        if (setIfAbsent(key, initial)) {
            return new Begin(Outcome.PROCEED, null, null, null, null);
        }
        State existing = read(key);
        if (existing == null) {
            // 记录在两次操作之间过期：再抢一次，抢到即视为首次
            if (setIfAbsent(key, initial)) {
                return new Begin(Outcome.PROCEED, null, null, null, null);
            }
            existing = read(key);
            if (existing == null) {
                return new Begin(Outcome.PROCEED, null, null, null, null);
            }
        }
        if (existing.hash() != null && hash != null && !existing.hash().equals(hash)) {
            return new Begin(Outcome.CONFLICT, null, null, null, null);
        }
        if (STATE_PROCESSING.equals(existing.state())) {
            return new Begin(Outcome.IN_PROGRESS, null, null, null, null);
        }
        if (KIND_SSE.equals(existing.kind()) && existing.frames() != null) {
            return new Begin(Outcome.REPLAY, null, null, null, existing.frames());
        }
        if (KIND_JSON.equals(existing.kind()) && existing.body() != null) {
            return new Begin(Outcome.REPLAY, existing.contentType(), existing.status(), existing.body(), null);
        }
        return new Begin(Outcome.IN_PROGRESS, null, null, null, null);
    }

    public void completeJson(String userId, String requestId, String hash,
                             int status, String contentType, String body) {
        write(userId, requestId, new State(hash, STATE_DONE, KIND_JSON, status, contentType, body, null));
    }

    public void completeSse(String userId, String requestId, String hash, List<SseFrame> frames) {
        int chars = frames.stream()
                .mapToInt(frame -> (frame.data() == null ? 0 : frame.data().length()) + 32)
                .sum();
        List<SseFrame> cached = chars > MAX_FRAME_CHARS ? null : frames;
        if (cached == null) {
            log.warn("SSE 帧缓存超过上限，跳过重放 userId={} requestId={} chars={}", userId, requestId, chars);
        }
        write(userId, requestId, new State(hash, STATE_DONE, KIND_SSE, null, null, null, cached));
    }

    public void abandon(String userId, String requestId) {
        try {
            redisTemplate.delete(key(userId, requestId));
        } catch (RuntimeException ex) {
            log.warn("幂等记录清理失败 userId={} requestId={} error={}", userId, requestId, ex.getMessage());
        }
    }

    /**
     * 请求体摘要，用于区分「同键不同体」。
     */
    public String hash(String material) {
        if (material == null) {
            return null;
        }
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return "sha256:" + HexFormat.of().formatHex(digest.digest(material.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 不可用", ex);
        }
    }

    private boolean setIfAbsent(String key, State state) {
        try {
            return Boolean.TRUE.equals(redisTemplate.opsForValue().setIfAbsent(key, serialize(state), WINDOW));
        } catch (RuntimeException ex) {
            log.warn("幂等记录不可用，按降级策略放行 key={} error={}", key, ex.getMessage());
            return true;
        }
    }

    private void write(String userId, String requestId, State state) {
        try {
            redisTemplate.opsForValue().set(key(userId, requestId), serialize(state), WINDOW);
        } catch (RuntimeException ex) {
            log.warn("幂等结果写入失败 userId={} requestId={} error={}", userId, requestId, ex.getMessage());
        }
    }

    private State read(String key) {
        try {
            String raw = redisTemplate.opsForValue().get(key);
            return raw == null ? null : objectMapper.readValue(raw, State.class);
        } catch (Exception ex) {
            log.warn("幂等记录读取失败 key={} error={}", key, ex.getMessage());
            return null;
        }
    }

    private String serialize(State state) {
        try {
            return objectMapper.writeValueAsString(state);
        } catch (Exception ex) {
            throw new IllegalStateException("幂等记录序列化失败", ex);
        }
    }

    private String key(String userId, String requestId) {
        return KEY_PREFIX + userId + ":" + requestId;
    }

    public enum Outcome {
        /** 首次请求，继续执行 */
        PROCEED,
        /** 已完成，直接重放首次结果 */
        REPLAY,
        /** 同键不同体 */
        CONFLICT,
        /** 首次请求尚未完成 */
        IN_PROGRESS
    }

    /**
     * @param frames 仅在 SSE 重放时非空
     */
    public record Begin(Outcome outcome, String contentType, Integer status, String body, List<SseFrame> frames) {
    }

    /**
     * SSE 帧：{@code id} 与 {@code event} 原样重放，{@code data} 为已序列化的 JSON。
     */
    public record SseFrame(String id, String event, String data) {
    }

    private record State(String hash, String state, String kind, Integer status,
                         String contentType, String body, List<SseFrame> frames) {
    }

    /**
     * 流式响应帧收集器，由 {@code SseEventWriter} 调用；超出上限后停止收集。
     */
    public static final class FrameCollector {

        private final List<SseFrame> frames = new ArrayList<>();
        private int chars;

        public void add(String id, String event, String data) {
            if (chars > MAX_FRAME_CHARS) {
                return;
            }
            frames.add(new SseFrame(id, event, data));
            chars += data == null ? 0 : data.length();
        }

        public List<SseFrame> frames() {
            return List.copyOf(frames);
        }
    }
}
