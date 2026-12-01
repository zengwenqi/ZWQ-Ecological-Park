package com.agenthub.blog.ws;

import com.agenthub.blog.dto.BarrageView;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;

/**
 * 弹幕广播：维护在线会话，新弹幕落库后实时推给所有连接。
 *
 * <p>单实例内存广播；多实例部署时把 {@link #broadcast} 换成 Redis pub/sub 即可，调用方不变。
 * 每 25 秒发一次心跳，避免反向代理把空闲连接掐断。</p>
 */
@Component
public class BarrageBroadcaster {

    private static final Logger log = LoggerFactory.getLogger(BarrageBroadcaster.class);
    private static final String PING = "{\"type\":\"ping\"}";
    private static final long HEARTBEAT_SECONDS = 25;

    private final Set<WebSocketSession> sessions = ConcurrentHashMap.newKeySet();
    private final ScheduledExecutorService heartbeat = Executors.newSingleThreadScheduledExecutor(runnable -> {
        Thread thread = new Thread(runnable, "barrage-heartbeat");
        thread.setDaemon(true);
        return thread;
    });
    private final ObjectMapper objectMapper;

    public BarrageBroadcaster(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
        heartbeat.scheduleAtFixedRate(() -> sendAll(PING),
                HEARTBEAT_SECONDS, HEARTBEAT_SECONDS, TimeUnit.SECONDS);
    }

    public void add(WebSocketSession session) {
        sessions.add(session);
    }

    public void remove(WebSocketSession session) {
        sessions.remove(session);
    }

    public void sendSnapshot(WebSocketSession session, List<BarrageView> items) {
        send(session, json(Map.of("type", "snapshot", "items", items)));
    }

    public void broadcast(BarrageView view) {
        sendAll(json(Map.of("type", "new", "item", view)));
    }

    private void sendAll(String payload) {
        for (WebSocketSession session : sessions) {
            send(session, payload);
        }
    }

    private void send(WebSocketSession session, String payload) {
        if (!session.isOpen()) {
            sessions.remove(session);
            return;
        }
        try {
            synchronized (session) {
                session.sendMessage(new TextMessage(payload));
            }
        } catch (IOException | IllegalStateException ex) {
            sessions.remove(session);
            log.debug("弹幕推送失败，移除会话 {}：{}", session.getId(), ex.getMessage());
        }
    }

    private String json(Object payload) {
        try {
            return objectMapper.writeValueAsString(payload);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("弹幕消息序列化失败", ex);
        }
    }
}
