package com.agenthub.chat.stream;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.http.MediaType;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;
import java.util.concurrent.atomic.AtomicLong;

/**
 * SSE 帧写入器。
 *
 * <p>单写锁保证 {@code id} 单调递增且帧不交错；{@code id} 从 1 开始，
 * 心跳注释不占用 {@code id}（契约 §11.1）。</p>
 *
 * <p>可选 {@link SseFrameRecorder} 用于幂等重放：所有业务帧按写入顺序缓存，
 * 流结束后由服务层持久化，重复请求原样重放。</p>
 */
public class SseEventWriter {

    private static final MediaType TEXT_UTF8 = new MediaType("text", "plain", java.nio.charset.StandardCharsets.UTF_8);

    private final SseEmitter emitter;
    private final ObjectMapper objectMapper;
    private final SseFrameRecorder recorder;
    private final AtomicLong sequence = new AtomicLong();

    public SseEventWriter(SseEmitter emitter, ObjectMapper objectMapper) {
        this(emitter, objectMapper, null);
    }

    public SseEventWriter(SseEmitter emitter, ObjectMapper objectMapper, SseFrameRecorder recorder) {
        this.emitter = emitter;
        this.objectMapper = objectMapper;
        this.recorder = recorder;
    }

    public synchronized void send(String event, Object payload) throws IOException {
        String json;
        try {
            json = objectMapper.writeValueAsString(payload);
        } catch (JsonProcessingException ex) {
            throw new IOException("SSE 事件序列化失败", ex);
        }
        long id = sequence.incrementAndGet();
        try {
            emitter.send(SseEmitter.event()
                    .id(Long.toString(id))
                    .name(event)
                    .data(json, TEXT_UTF8));
        } catch (IllegalStateException ex) {
            throw new IOException("SSE 连接已关闭", ex);
        }
        if (recorder != null) {
            recorder.record(Long.toString(id), event, json);
        }
    }

    /**
     * 幂等重放：按首次请求的 {@code id} 与原始 JSON 原样输出，不占用当前序号。
     */
    public synchronized void sendRaw(String id, String event, String json) throws IOException {
        try {
            emitter.send(SseEmitter.event()
                    .id(id)
                    .name(event)
                    .data(json, TEXT_UTF8));
        } catch (IllegalStateException ex) {
            throw new IOException("SSE 连接已关闭", ex);
        }
    }

    /**
     * 供上游回调使用：把受检异常转为运行时异常，便于中断生成。
     */
    public void sendUnchecked(String event, Object payload) {
        try {
            send(event, payload);
        } catch (IOException ex) {
            throw new ClientGoneException("写入 SSE 失败", ex);
        }
    }

    /**
     * 心跳注释，异常忽略：连接已断开时由流线程的 finally 负责清理。
     */
    public synchronized void ping() {
        try {
            emitter.send(SseEmitter.event().comment("ping"));
        } catch (IOException | IllegalStateException ignored) {
            // 心跳失败不影响主线，连接状态由下一次业务写入感知
        }
    }

    /**
     * 帧记录回调，签名与 {@link SseEventWriter#sendRaw} 对应。
     */
    @FunctionalInterface
    public interface SseFrameRecorder {
        void record(String id, String event, String json);
    }
}
